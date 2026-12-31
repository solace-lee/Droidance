#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 YBBLab
# SPDX-License-Identifier: Apache-2.0
"""Minimal remote-worker server for Droidance.

Protocol (all /v1 routes require Authorization: Bearer <token> when --token is set):
  POST /v1/tasks                 {"instruction": "...", "context": "..."}
  GET  /v1/tasks/<job_id>
  POST /v1/tasks/<job_id>/approval  {"decision": "approve"|"deny", "note": "..."}
  POST /v1/tasks/<job_id>/cancel

By default the server only echoes the instruction (safe connectivity test). Pass
--allow-exec to run instructions with the system shell in --workdir. Pass
--require-approval to hold each job in waiting_approval until the client approves it.

Example:
  python3 remote_worker_server.py --host 127.0.0.1 --port 8787 \
      --token "$DROIDANCE_WORKER_TOKEN" --allow-exec --workdir /srv/droidance
"""

from __future__ import annotations

import argparse
import json
import os
import signal
import subprocess
import sys
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

MAX_BODY_BYTES = 64 * 1024
MAX_RESULT_CHARS = 24_000


class Job:
    def __init__(self, instruction: str, context: str, require_approval: bool) -> None:
        now = time.time()
        self.job_id = uuid.uuid4().hex[:16]
        self.instruction = instruction
        self.context = context
        self.status = "waiting_approval" if require_approval else "queued"
        self.approval_prompt = f"Run on worker: {instruction[:600]}" if require_approval else None
        self.result = ""
        self.error: str | None = None
        self.artifacts: list[str] = []
        self.created_at = now
        self.updated_at = now
        self.cancel_requested = False
        self.process: subprocess.Popen[str] | None = None

    def snapshot(self) -> dict[str, Any]:
        data: dict[str, Any] = {
            "job_id": self.job_id,
            "status": self.status,
            "result": self.result,
            "artifacts": list(self.artifacts),
            "created_at": self.created_at,
            "updated_at": self.updated_at,
        }
        if self.approval_prompt:
            data["approval_prompt"] = self.approval_prompt
        if self.error:
            data["error"] = self.error
        return data


class WorkerState:
    def __init__(self, args: argparse.Namespace) -> None:
        self.token = args.token or ""
        self.workdir = Path(args.workdir).resolve()
        self.allow_exec = args.allow_exec
        self.require_approval = args.require_approval
        self.timeout = args.timeout
        self.jobs: dict[str, Job] = {}
        self.lock = threading.Lock()
        self.pool = ThreadPoolExecutor(max_workers=max(1, args.workers), thread_name_prefix="droidance-job")
        self.workdir.mkdir(parents=True, exist_ok=True)
        (self.workdir / "artifacts").mkdir(exist_ok=True)

    def submit(self, instruction: str, context: str) -> Job:
        job = Job(instruction, context, self.require_approval)
        with self.lock:
            self.jobs[job.job_id] = job
        if not self.require_approval:
            self.pool.submit(self._run, job.job_id)
        return job

    def get(self, job_id: str) -> Job | None:
        with self.lock:
            return self.jobs.get(job_id)

    def approve(self, job_id: str, decision: str, note: str) -> tuple[int, dict[str, Any]]:
        with self.lock:
            job = self.jobs.get(job_id)
            if job is None:
                return 404, {"error": "job_not_found"}
            if job.status != "waiting_approval":
                return 409, {"error": f"job_not_waiting_for_approval (status={job.status})"}
            normalized = decision.strip().lower()
            if normalized in {"approve", "approved", "allow", "yes"}:
                job.approval_prompt = None
                job.status = "queued"
                job.updated_at = time.time()
                if note.strip():
                    job.context = (job.context + "\nApproval note: " + note.strip()).strip()
                should_run = True
            elif normalized in {"deny", "denied", "reject", "no"}:
                job.approval_prompt = None
                job.status = "cancelled"
                job.error = "Approval denied" + (f": {note.strip()}" if note.strip() else "")
                job.updated_at = time.time()
                should_run = False
            else:
                return 400, {"error": "decision_must_be_approve_or_deny"}
        if should_run:
            self.pool.submit(self._run, job_id)
        with self.lock:
            current = self.jobs[job_id]
            return 200, current.snapshot()

    def cancel(self, job_id: str) -> tuple[int, dict[str, Any]]:
        process: subprocess.Popen[str] | None = None
        with self.lock:
            job = self.jobs.get(job_id)
            if job is None:
                return 404, {"error": "job_not_found"}
            if job.status in {"completed", "failed", "cancelled"}:
                return 200, job.snapshot()
            job.cancel_requested = True
            job.approval_prompt = None
            job.status = "cancelled"
            job.error = "Cancelled by user"
            job.updated_at = time.time()
            process = job.process
        if process is not None and process.poll() is None:
            _terminate_process(process, force=False)
        with self.lock:
            return 200, self.jobs[job_id].snapshot()

    def _run(self, job_id: str) -> None:
        with self.lock:
            job = self.jobs.get(job_id)
            if job is None or job.cancel_requested:
                return
            job.status = "running"
            job.updated_at = time.time()
            instruction = job.instruction

        if not self.allow_exec:
            with self.lock:
                current = self.jobs.get(job_id)
                if current is not None and not current.cancel_requested:
                    current.status = "completed"
                    current.result = (
                        "Echo mode (--allow-exec not enabled).\n"
                        f"Instruction: {instruction}"
                    )
                    current.updated_at = time.time()
            return

        artifact_dir = self.workdir / "artifacts" / job_id
        stdout_path = artifact_dir / "stdout.txt"
        stderr_path = artifact_dir / "stderr.txt"
        try:
            artifact_dir.mkdir(parents=True, exist_ok=True)
            process = _start_process(instruction, self.workdir)
            with self.lock:
                current = self.jobs.get(job_id)
                if current is None or current.cancel_requested:
                    _terminate_process(process, force=True)
                    return
                current.process = process
            try:
                stdout, stderr = process.communicate(timeout=self.timeout)
            except subprocess.TimeoutExpired:
                _terminate_process(process, force=True)
                stdout, stderr = process.communicate()
                with self.lock:
                    current = self.jobs.get(job_id)
                    if current is not None and not current.cancel_requested:
                        current.status = "failed"
                        current.error = f"Timed out after {self.timeout}s"
                        current.updated_at = time.time()
                return
            stdout_path.write_text(stdout or "", encoding="utf-8", errors="replace")
            stderr_path.write_text(stderr or "", encoding="utf-8", errors="replace")
            combined = (stdout or "")
            if stderr:
                combined += ("\n[stderr]\n" + stderr) if combined else stderr
            combined = combined[:MAX_RESULT_CHARS]
            with self.lock:
                current = self.jobs.get(job_id)
                if current is None or current.cancel_requested:
                    return
                current.process = None
                current.result = combined
                current.artifacts = [str(stdout_path), str(stderr_path)]
                if process.returncode == 0:
                    current.status = "completed"
                else:
                    current.status = "failed"
                    current.error = f"Command exited with code {process.returncode}"
                current.updated_at = time.time()
        except Exception as exc:  # noqa: BLE001 - surface any worker failure as a job error
            with self.lock:
                current = self.jobs.get(job_id)
                if current is not None and not current.cancel_requested:
                    current.status = "failed"
                    current.error = f"{type(exc).__name__}: {exc}"
                    current.updated_at = time.time()


class Handler(BaseHTTPRequestHandler):
    server_version = "DroidanceRemoteWorker/1.0"
    state: WorkerState

    def log_message(self, fmt: str, *args: Any) -> None:  # noqa: A003
        sys.stderr.write("[worker] %s - %s\n" % (self.address_string(), fmt % args))

    def _send(self, status: int, payload: dict[str, Any]) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self) -> bool:
        token = self.state.token
        if not token:
            return True
        header = self.headers.get("Authorization", "")
        return header == f"Bearer {token}"

    def _guard(self) -> bool:
        if self._authorized():
            return True
        self._send(401, {"error": "unauthorized"})
        return False

    def _read_json(self) -> dict[str, Any] | None:
        raw_length = self.headers.get("Content-Length", "0")
        try:
            length = int(raw_length)
        except ValueError:
            self._send(400, {"error": "invalid_content_length"})
            return None
        if length < 0 or length > MAX_BODY_BYTES:
            self._send(413, {"error": "request_too_large"})
            return None
        raw = self.rfile.read(length) if length else b"{}"
        try:
            parsed = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            self._send(400, {"error": "invalid_json"})
            return None
        if not isinstance(parsed, dict):
            self._send(400, {"error": "json_object_required"})
            return None
        return parsed

    def do_POST(self) -> None:  # noqa: N802
        if not self._guard():
            return
        path = urlparse(self.path).path.rstrip("/")
        parts = [part for part in path.split("/") if part]
        if parts == ["v1", "tasks"]:
            body = self._read_json()
            if body is None:
                return
            instruction = str(body.get("instruction", "")).strip()
            if not instruction:
                self._send(400, {"error": "instruction_required"})
                return
            context = str(body.get("context", "") or "")
            job = self.state.submit(instruction[:16_000], context[:8_000])
            self._send(202, job.snapshot())
            return
        if len(parts) == 4 and parts[:2] == ["v1", "tasks"] and parts[3] == "approval":
            body = self._read_json()
            if body is None:
                return
            decision = str(body.get("decision", ""))
            note = str(body.get("note", "") or "")
            status, payload = self.state.approve(parts[2], decision, note[:1_000])
            self._send(status, payload)
            return
        if len(parts) == 4 and parts[:2] == ["v1", "tasks"] and parts[3] == "cancel":
            status, payload = self.state.cancel(parts[2])
            self._send(status, payload)
            return
        self._send(404, {"error": "not_found"})

    def do_GET(self) -> None:  # noqa: N802
        if not self._guard():
            return
        path = urlparse(self.path).path.rstrip("/")
        parts = [part for part in path.split("/") if part]
        if parts == ["v1", "health"]:
            self._send(200, {"status": "ok", "service": "droidance-remote-worker"})
            return
        if len(parts) == 3 and parts[:2] == ["v1", "tasks"]:
            job = self.state.get(parts[2])
            if job is None:
                self._send(404, {"error": "job_not_found"})
            else:
                with self.state.lock:
                    self._send(200, job.snapshot())
            return
        self._send(404, {"error": "not_found"})


def _start_process(instruction: str, workdir: Path) -> subprocess.Popen[str]:
    if os.name == "nt":
        command = ["powershell", "-NoProfile", "-NonInteractive", "-Command", instruction]
        flags = getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0)
        return subprocess.Popen(
            command,
            cwd=str(workdir),
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            creationflags=flags,
        )
    return subprocess.Popen(
        ["/bin/sh", "-lc", instruction],
        cwd=str(workdir),
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        start_new_session=True,
    )


def _terminate_process(process: subprocess.Popen[str], force: bool) -> None:
    if process.poll() is not None:
        return
    if os.name == "nt":
        try:
            command = ["taskkill"] + (["/F"] if force else []) + ["/T", "/PID", str(process.pid)]
            subprocess.run(
                command,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                timeout=5,
                check=False,
            )
        except Exception:  # noqa: BLE001
            process.kill()
        return
    try:
        os.killpg(os.getpgid(process.pid), signal.SIGKILL if force else signal.SIGTERM)
    except (ProcessLookupError, PermissionError, OSError):
        try:
            process.kill() if force else process.terminate()
        except OSError:
            pass


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Droidance remote-worker reference server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--token", default=os.environ.get("DROIDANCE_WORKER_TOKEN", ""))
    parser.add_argument("--workdir", default=os.getcwd())
    parser.add_argument("--timeout", type=int, default=120)
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--allow-exec", action="store_true", help="Run instructions with /bin/sh -lc")
    parser.add_argument("--require-approval", action="store_true", help="Hold jobs until approved via API")
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    if args.host not in {"127.0.0.1", "localhost", "::1"} and not args.token:
        print("Refusing to bind a non-loopback address without --token.", file=sys.stderr)
        return 2
    if args.allow_exec and not args.token:
        print("Warning: --allow-exec is enabled without --token on a loopback address only.", file=sys.stderr)
    state = WorkerState(args)
    Handler.state = state
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(
        f"Droidance remote worker listening on http://{args.host}:{args.port} "
        f"(exec={args.allow_exec}, approval={args.require_approval}, auth={'token' if args.token else 'none'})",
        file=sys.stderr,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
        state.pool.shutdown(wait=False, cancel_futures=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
