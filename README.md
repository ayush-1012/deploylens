# deploylens
deploylens is a system that help you maintain incidents in the ai era and keep the system live and make engineers resolve asap instead of juggling between multiple tools. 

## Run it locally

Needs Docker only.

```bash
docker compose up --build
```

Account emails (verification, reset, invitations) appear at http://localhost:8025.

Open http://localhost:8080, create an organisation, create an API key in **Settings**, and post events with the `curl` command shown there. Upload a runbook in **Documents**, then open an incident from the **Timeline** and investigate it.

Locally, SQS and S3 are stand-ins, and the model is a deterministic substitute: it finds and lists related evidence but does not reason about it. Nothing needs an AWS account.

## Develop

| Task | Command |
|---|---|
| Backend tests (needs Docker) | `cd backend && ./mvnw test` |
| Dashboard with live reload | `cd frontend && npm install && npm run dev` |
| Stop and delete local data | `docker compose down -v` |

## How it fits together

- `backend/` Spring Boot. One image runs as the web API or, with `WORKER_ENABLED=true`, as the queue worker.
- `frontend/` React and TypeScript, built into the same image.
- `infra/` Terraform for AWS.
- Customer data is separated by PostgreSQL row-level security. The app connects as a role that cannot bypass it; `TenantIsolationTest` fails if a new table is left unprotected.
- Design: `docs/superpowers/specs/`. Operations: `docs/runbook.md`.

## Connect GitHub

Register a GitHub App (Settings → Developer settings → GitHub Apps):

- Callback URL: `https://<your-host>/api/github/callback`, with **Request user authorization (OAuth) during installation** on.
- Webhook URL: `https://<your-host>/api/webhooks/github`, with a random secret.
- Repository permissions, all read-only: Contents, Pull requests, Actions, Deployments, Metadata.
- Events: Push, Pull request, Workflow run, Deployment status.

Then set `GITHUB_APP_SLUG`, `GITHUB_APP_ID`, `GITHUB_PRIVATE_KEY`, `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET` and `GITHUB_WEBHOOK_SECRET` (in `.env` locally, which Git ignores). GitHub has to be able to reach the host, so for local testing use a tunnel.

## Deploy to AWS

Not yet applied to a real account; expect to fix things on the first run. It costs money while it exists.

1. Have a domain certificate in ACM, a verified SES sender with SMTP credentials stored in Secrets Manager, Bedrock model access, and a private S3 bucket for Terraform state. Check that the embedding model is available in your region.
2. In `infra/`: `terraform init -backend-config="bucket=<state-bucket>" -backend-config="region=<region>"`, then `terraform apply -var desired_count=0` with the other variables.
3. Set the repository variables `AWS_REGION` and `AWS_DEPLOY_ROLE`, then run the **Deploy** workflow once. Its last step waits on services with no tasks, which is fine.
4. `terraform apply -var signup_enabled=true` with the default `desired_count`, point your domain at the load balancer, create your account, then apply again without that variable to close sign-up.
5. To stop paying: `terraform destroy`.
