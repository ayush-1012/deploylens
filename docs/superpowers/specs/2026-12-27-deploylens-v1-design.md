# DeployLens v1 design

Status: approved 2026-12-27.

## Intent

A SaaS that connects a team's GitHub activity, deployments, incidents and documents, and helps investigate "why did this break?" with cited evidence.

In priority order:

1. Learn production engineering by building it.
2. Have something that can be shown on a resume.
3. Grow it into a product that can be pitched and charged for.

When these conflict, the higher one wins. Existing incident tools (incident.io, Rootly) are the inspiration; differentiating features come later.

## Goals

- A team signs up, connects a GitHub repository, sends deployment and incident events, uploads documents, asks about an incident and gets an answer with citations.
- One customer can never see another's data.
- It runs locally with one command, and on AWS from infrastructure code that can also remove it.
- The builder can explain every part.

## Non-goals for v1

Billing, single sign-on, compliance certification, microservices, Kubernetes, sources other than GitHub (GitLab comes later), automatic remediation, mobile.

## Anti-goals

- Code the learner has not studied and cannot explain.
- Answers without evidence. If the evidence is not there, it says so.
- AWS resources left billing while unused.
- Building several steps at once.

## Constraints

- Backend: Java 25 LTS, Spring Boot 4.x (latest stable at project start), REST.
- Frontend: React with TypeScript.
- AWS: SQS, S3, Bedrock, RDS PostgreSQL with pgvector, ECS Fargate, ECR, CloudWatch, IAM task roles.
- The learner writes the code. The assistant explains, sets each task, reviews, and helps with repetitive work.
- An old AWS account exists; its state and any credit are checked at step 4.
- The learner is assumed to know some Java and to be new to Spring Boot and AWS.

## Approaches

| Approach | Trade-off |
|---|---|
| Cloud first: deploy an empty app, then add features | Early deployment practice, but AWS, Spring and networking at once, and cost while studying |
| **Local first, deploy early (chosen)** | Learn each part before hosting it; AWS arrives at step 4 |

## Decisions

Agreed: local first; the stack above.

Proposed (builder's calls, open to change):

- One Spring Boot application, split into modules by feature. The queue worker is the same code started in worker mode.
- Every customer-owned row carries an organisation id, enforced in the application and by PostgreSQL row-level security. A test proves one organisation cannot read another's data.
- Maven, Flyway for schema changes, Testcontainers for tests against real PostgreSQL.
- Docker Compose for local development. Local stand-ins for SQS and S3 are picked at the step that needs them.
- Email and password login with server-side sessions (Spring Security).
- GitHub access is through a GitHub App with read-only permissions and short-lived tokens. Its private key is kept secret. Webhook signatures are verified.
- Deleting an organisation deletes its data, including files and embeddings.
- GitHub Actions for the project's own pipeline, so DeployLens can later ingest its own history.
- Terraform for AWS.
- Deployment events come from GitHub webhooks and from a DeployLens API (with API keys) that any tool can post to. Incident events come through the same API.
- Ingested from github.com only: commits with size-capped diffs, pull requests, Actions workflow runs, plus a limited backfill of recent history on connect. GitHub Enterprise Server is later.
- v1 runs on your own and made-up data. Before any outside team uses it with real data, a separate hardening step adds password reset, email verification, invites, roles and backups.

## Steps

Each step: explain the concept, discuss, build, break it on purpose, fix it. A step is planned only when the previous one is done.

| Step | Study | Adds | Done when |
|---|---|---|---|
| 1 | Spring Boot, Docker, tests, CI | A service with a health check | One command runs it; CI runs tests and builds the image |
| 2 | PostgreSQL, migrations, authentication, tenancy | Accounts, organisations | Cross-organisation access test passes |
| 3 | Structured logs, metrics, errors | Request ids, health and metrics | A forced failure can be traced from logs |
| 4 | AWS networking, IAM, Terraform | Running on ECS with RDS | Deploy and destroy both work from code |
| 5 | Webhooks, queues, retries, idempotency | GitHub commits, pull requests, workflow runs; deployment and incident events | Duplicate and failed messages are handled, with a dead-letter queue |
| 6 | Object storage, chunking, embeddings | Document upload and indexing via S3 and Bedrock | Uploaded documents are searchable |
| 7 | Hybrid retrieval, evaluation | Keyword plus vector search | Scored against a fixed set of test questions |
| 8 | LLM orchestration, grounding, cost limits | Incident investigation with citations | Every claim links to a source; per-organisation usage is capped |

The dashboard starts at step 2 and grows only as each step needs it.

## Left to the builder

Package layout, table design, API shapes, chunking and ranking details, AWS sizing. Each is decided, and explained to the learner, at the step that needs it.
