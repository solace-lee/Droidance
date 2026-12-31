# Droidance remote worker (reference)

`remote_worker_server.py` implements the small HTTP protocol used by the
`remote_task` tool inside Droidance:

| Method | Path | Purpose |
| --- | --- | --- |
| `POST` | `/v1/tasks` | Submit `{ "instruction": "...", "context": "..." }`; returns `job_id` and `status`. |
| `GET` | `/v1/tasks/{job_id}` | Poll `status`, `result`, `artifacts`, `approval_prompt` and `error`. |
| `POST` | `/v1/tasks/{job_id}/approval` | Send `{ "decision": "approve" \| "deny", "note": "..." }`. |
| `POST` | `/v1/tasks/{job_id}/cancel` | Request cancellation. |

When a token is configured, every `/v1/*` request must include
`Authorization: Bearer <token>`. The token is entered in Droidance under
**Workbench > Approvals > MCP & agents > Remote workers** and is never returned
to the model.

## Run

```bash
# Connectivity test only (echoes instructions; no commands run)
python3 tools/remote_worker_server.py --host 127.0.0.1 --port 8787 --token change-me

# Run instructions in a working directory and require explicit approval per job
python3 tools/remote_worker_server.py --host 0.0.0.0 --port 8787 \
  --token "$DROIDANCE_WORKER_TOKEN" --workdir /srv/droidance \
  --allow-exec --require-approval
```

For servers reachable from the public internet, put the service behind HTTPS
(reverse proxy such as Caddy or Nginx) and use a long random token. The server
refuses to bind a non-loopback address without a token.

## Notes

- Jobs are kept in memory; restarting the worker clears job status.
- Results are truncated to 24,000 characters. With `--allow-exec`, stdout and
  stderr are also written under `<workdir>/artifacts/<job_id>/`.
- On Linux/macOS instructions run through `/bin/sh -lc`; on Windows they run
  through PowerShell.
- Remote output is untrusted data. Droidance records it as task evidence and
  does not treat it as new instructions or expanded permissions.
