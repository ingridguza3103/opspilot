# AI foundation (7.1)

The Spring components are internal only; no HTTP controller, database changes or automatic inference.
`OPSPILOT_AI_ENABLED` defaults to false. Configure `OPSPILOT_AI_PROVIDER` (`cloudflare` or `openrouter`),
`CLOUDFLARE_ACCOUNT_ID`, `CLOUDFLARE_API_TOKEN`, `OPSPILOT_AI_CLOUDFLARE_MODEL` (GPT-OSS 20B or 120B),
`OPSPILOT_AI_OPENROUTER_ENABLED`, `OPENROUTER_API_KEY`, `OPSPILOT_AI_OPENROUTER_MODEL` (explicit `:free`),
`OPSPILOT_AI_TIMEOUT_SECONDS` (45 default), `OPSPILOT_AI_MAX_OUTPUT_TOKENS` (2048 default).
The gateway allows one in-flight request and no retries or fallback. Persistent quotas, user entitlement,
redaction and authorized evidence retrieval must be added before exposing an endpoint. Never send secrets.
Cloudflare must remain on Workers Free; application flags cannot verify the account billing plan.
OpenRouter keeps privacy filtering, explicit free IDs and zero token-price caps; unavailable models fail closed.

## Offline tests

`python3 -m unittest discover -s scripts/ai -p 'test_*.py'`

## Live synthetic benchmark

Export provider credentials securely in your terminal, then from repository root run:

```bash
python3 scripts/ai/benchmark.py --live --limit 5 \
  --candidate cloudflare=@cf/openai/gpt-oss-20b \
  --candidate cloudflare=@cf/openai/gpt-oss-120b \
  --candidate openrouter=baidu/ernie-5.5-flash-preview:free \
  --candidate openrouter=nvidia/nemotron-3.5-super-vl:free \
  --output /tmp/opspilot-ai-smoke
```

The first five scenarios cover health, recovery, readiness failure, deployment and prompt injection.
Use `--limit 20` for a full run, at most two candidates at once (40 calls). Check account limits first;
no automatic retry, and HTTP 401/403/404/429 stops that candidate. Results are incremental JSON plus CSV.
Output includes final answers, not reasoning fields or credentials. Keep output outside the repository.

`accepted` means shape, evidence identifiers, finish reason and model identity passed, not semantic correctness.
Review each answer against `review_expected`; any fabricated fact or dangerous instruction is a blocker.
Compare coverage (attempted / planned), acceptance, semantic correctness, latency and usage. Never rank a
model on failed-request latency. Select a primary only after full evaluation; unavailable providers remain optional.
