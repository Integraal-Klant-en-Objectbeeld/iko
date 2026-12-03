<img src="iko-logo-wide.png" alt="Iko Logo">

### Integraal Klant & Objectbeeld (IKO)

![Version: 1.6.0](https://img.shields.io/badge/Version-1.6.0-informational?style=flat-square)  

IKO is a Kotlin/Spring Boot Application that uses Apache Camel to integrate with external systems via connectors. It ships with an admin UI and a Docker-based local environment.

---

### Features
- Spring Boot 4.2.x (Spring Framework 7, Tomcat 11), Apache Camel 4.22.x LTS, Kotlin 2.4, JDK 21
- OAuth2 (Keycloak) for admin login and JWT resource server
- Redis caching for improved performance
- Prometheus metrics endpoint for monitoring
- Dockerfile for containerized runs and GitHub Actions CI/CD

---

### Prerequisites
- Docker and Docker Compose
- GitHub account (to use CI/CD workflows)
- For local development: JDK 21 and Gradle wrapper

---

### Quick start with Docker
1. Start the local stack:
   ```bash
   docker compose up -d
   ```
   This starts only the supporting services (database, Redis, Keycloak, etc.). The IKO application itself is **not** included by default — it is expected to be run via IntelliJ IDEA or `./gradlew bootRun` during development.

   To also run the IKO application container, include the `standalone` profile:
   ```bash
   docker compose --profile standalone up -d
   ```
2. Add a hosts entry so Keycloak tokens use the hostname expected by configuration:
   ```text
   127.0.0.1 keycloak
   ```
3. Open the admin UI: `http://localhost:8080/admin`

Notes:
- The shipped `Dockerfile` (repo root) builds a runnable IKO container.
- The compose file provides dependent services and sets up Keycloak for local login.

---

### Local development
- One-time: enable the repo git hooks so the README version badge stays in sync with `gradle.properties`:
  ```bash
  git config core.hooksPath .githooks
  ```
- Copy `.env.template` to `.env` and adjust values to your local setup.
- For HTML live-refresh during local dev only, `.env.template` includes:
  ```
  SPRING_THYMELEAF_PREFIX=file:src/main/resources/templates/
  # SPRING_WEB_RESOURCES_STATIC-LOCATIONS=file:src/main/resources/static/
  ```
  Remove or comment these when running inside Docker (the application defaults to classpath locations in `application.yml`).
- Run the app via Gradle (env injected by the Dotenv Gradle plugin):
  ```bash
  ./gradlew bootRun
  ```

---

### Configuration overview
- Main config: `src/main/resources/application.yml`
    - Disables OSIV (`spring.jpa.open-in-view=false`)
    - Camel YAML routes path: `classpath:camel/*.yaml`
    - Security: OAuth2/OIDC login for admin (roles claim + required admin roles configurable via `iko.security.admin.rolesClaim` / `iko.security.admin.authorities`) and JWT resource server for APIs (authorities from claim `resource_access.iko.roles`)
    - Admin session timeout: the warning modal and server session are driven by `iko.security.admin.session.timeout` (default `30m`) and `iko.security.admin.session.warning-before` (default `2m`). The modal appears after `timeout - warning-before` of inactivity, then counts down for `warning-before`. `server.servlet.session.timeout` is bound to `timeout`, so they stay in sync.
        - Override locally via `.env` (Spring relaxed binding):
          ```
          IKO_SECURITY_ADMIN_SESSION_TIMEOUT=30m
          IKO_SECURITY_ADMIN_SESSION_WARNINGBEFORE=2m
          ```
        - For quick manual testing, use short values such as `45s` / `30s` (modal after 15s of inactivity).
    - Session cookie security: `SERVER_SERVLET_SESSION_COOKIE_SECURE` controls the `Secure` flag on both the `JSESSIONID` and `XSRF-TOKEN` cookies. Leave `false` for local HTTP development (`http://localhost:8080`); set to `true` in any environment that serves the admin UI over HTTPS (production behind a TLS-terminating proxy). The cookies are always issued with `SameSite=Lax`; `server.request.header.forwarded.strategy: framework` lets Spring honour `X-Forwarded-Proto` from the ingress.
      ```
      SERVER_SERVLET_SESSION_COOKIE_SECURE=false
      ```
    - Camel SSL context (optional, mTLS): when a connector calls an HTTPS endpoint that requires mutual TLS, configure a global Camel `SSLContextParameters` via these properties. They are picked up by Camel Spring Boot auto-configuration and applied to outbound HTTP components. Omit them entirely if no connector needs mTLS.
      ```
      # mTLS key material (client certificate IKO presents)
      CAMEL_SSL_KEYMANAGERS_KEYPASSWORD=changeit
      CAMEL_SSL_KEYMANAGERS_KEYSTORE_TYPE=JKS
      CAMEL_SSL_KEYMANAGERS_KEYSTORE_RESOURCE=file:./certs/client.jks
      CAMEL_SSL_KEYMANAGERS_KEYSTORE_PASSWORD=changeit

      # Trust material (CAs IKO trusts for the remote server cert)
      CAMEL_SSL_TRUSTMANAGERS_KEYSTORE_TYPE=JKS
      CAMEL_SSL_TRUSTMANAGERS_KEYSTORE_RESOURCE=file:./certs/truststore.jks
      CAMEL_SSL_TRUSTMANAGERS_KEYSTORE_PASSWORD=changeit
      ```
      Dev keystores and a regeneration script live under [`certs/`](./certs/README.md); replace with real key material in deployed environments and source the passwords from a secret store rather than `.env`.
    - Logging: request/route logging events can be persisted to the database and pruned on a schedule via the `iko.logging` properties.
        - `iko.logging.db.enabled` (default `false`): feature flag that toggles persisting logging events to the database. Leave `false` to disable DB logging entirely.
        - `iko.logging.retention` (default `21d`): how long persisted logging events are kept before the deletion job removes them. Accepts a Spring `Duration` (e.g. `21d`, `48h`).
        - `iko.logging.deletionCron` (default `0 0 4 * * ?`): Spring cron expression controlling when the deletion job runs (daily at 04:00 by default).
        - Override locally via `.env` (Spring relaxed binding):
          ```
          IKO_LOGGING_DB_ENABLED=false
          IKO_LOGGING_RETENTION=21d
          IKO_LOGGING_DELETIONCRON=0 0 4 * * ?
          ```

---

### Build and test
- Run tests:
  ```bash
  ./gradlew test
  ```
- Build the application JAR:
  ```bash
  ./gradlew build
  ```
- Build a local Docker image:
  ```bash
  docker build -t iko:local .
  ```

---

### End-to-end tests (Playwright)

A Playwright end-to-end suite lives under [`e2e/`](./e2e). It drives a **fully running stack** through a real browser (Admin UI OAuth2/OIDC login, Connectors and Aggregated Data Profiles screens) and over raw HTTP (the public REST API, including the Camel per-endpoint / per-profile role checks).

The suite does **not** start the app itself — it always targets an already-running stack. `docker-compose-e2e.yaml` brings up the built app image plus Postgres, Redis, a live Keycloak (`valtimo` realm) and a BRP personen mock, and mounts the deterministic Flyway seed in `e2e/seed/` (kept out of `src/` so it can never reach a real database).

Run it locally:
```bash
# 1. Bring up the full e2e stack (app + Postgres + Redis + Keycloak + BRP mock)
docker compose -f docker-compose-e2e.yaml up -d --build

# 2. Wait until the app reports readiness (actuator published on 9090)
./scripts/wait-for-health.sh http://localhost:9090/actuator/health/readiness

# 3. Install dependencies + browsers and run the suite
cd e2e
npm ci
npx playwright install --with-deps
npx playwright test

# 4. Inspect the HTML report
npx playwright show-report

# 5. Tear the stack down (removes volumes)
cd ..
docker compose -f docker-compose-e2e.yaml down -v
```

Useful extras:
- `npm run typecheck` (in `e2e/`) type-checks the suite without running it (`tsc --noEmit`).
- Configuration (base URLs, Keycloak realm/client, seeded users) lives in `e2e/fixtures/env.ts` and is overridable via `E2E_*` environment variables; the defaults match `docker-compose-e2e.yaml`.

> CI runs this suite automatically on release-candidate branches — see [End-to-end (Playwright)](#end-to-end-playwright-githubworkflowse2eyml) below.

---

### Admin UI
- URL: `http://localhost:8080/admin`
- Tutorial (Aggregated Data Profile):
  https://docs.integraal-klant-objectbeeld.nl/admin-configuratie/samengesteld-gegevensprofiel-aanmaken

---

### CI/CD

#### Validate Build (`.github/workflows/validate-build.yml`)
- Triggered on `pull_request` targeting the `main` branch.
- Runs gradle build on the sources to make sure the sources build.
- Is a requirement for merging a pull request to the `main` branch.
  - Failing builds will not be allowed to merge.

#### Snapshot workflow (`.github/workflows/snapshot-releases.yml`)
- Triggered on `push` to the `main` branch or a manual `workflow_dispatch` against a chosen branch.
- Builds the Docker image with Buildx (single-arch `linux/amd64`).
- On `push` to `main`, pushes to GHCR (`ghcr.io/<owner>/<repo>`) with tags such as:
    - `main` (default branch)
    - `sha-<short>`
    - `snapshot-YYYYMMDDHHmm`
    - `branch-<name>` for non-main branches
- Adds OCI labels/annotations (title, description, revision, source, created).

#### End-to-end (Playwright) (`.github/workflows/e2e.yml`)
- Triggered on `push` to release-candidate branches only (`rc/X.Y.Z`, e.g. `rc/1.5.0`), matching the repo's `rc/*` branch convention.
- Boots the full e2e stack via `docker-compose-e2e.yaml` (built app image + Postgres + Redis + live Keycloak + BRP mock).
- Gates on the actuator readiness probe (`scripts/wait-for-health.sh`) before running the Playwright suite against the running app.
- Tears the stack down (`down -v`) and archives the Playwright HTML report as a build artifact (7-day retention), even on failure.
- It does **not** run on `pull_request` or on `main`; to exercise it, push (or open) a `rc/X.Y.Z` branch.

#### Manual release workflow (`.github/workflows/start-manual-release.yml`)
This workflow is used to cut a formal release that publishes a versioned container image and a GitHub Release.

- Trigger: manually via the Actions tab (`workflow_dispatch`).
- Input: `version` — a semantic version like `1.2.3` or `1.2.3-beta.1` (no leading `v`). The workflow validates this with a semver regex.
- Permissions: `contents: write` (create GitHub Release) and `packages: write` (push to GHCR).

How it works (two-job pipeline):
1. `build` job
    - Checks out code, sets up QEMU and Buildx.
    - Extracts Docker metadata for consistent OCI labels.
    - Builds the Docker image once and exports it as a `docker`-format TAR (`iko-image.tar`) tagged locally as `iko:iko-<epoch_seconds>`.
    - Uploads the TAR as a short-lived artifact.
2. `push` job
    - Downloads the image artifact and logs into GHCR with `GITHUB_TOKEN`.
    - Loads the image from the TAR and retags it as:
        - `ghcr.io/<owner>/<repo>:<version>`
        - `ghcr.io/<owner>/<repo>:latest`
    - Pushes both tags.
    - Creates a GitHub Release with tag `v<version>` and autogenerated release notes. If the version contains a `-` (e.g., `-rc.1`), the release is marked as a prerelease.

When to use it:
- Use `start-manual-release.yml` when you are ready to publish a stable or pre-release version to consumers.
- Use `snapshot-releases.yml` for continuous builds on `main` or for verifying PRs.

How to run a manual release:
1. Go to GitHub → Actions → `Start release`.
2. Click `Run workflow` and enter a semver (e.g., `1.3.0` or `1.3.0-rc.1`).
3. Confirm to start. After completion you will have:
    - GHCR images: `ghcr.io/<owner>/<repo>:<version>` and `:latest`.
    - GitHub Release: tag `v<version>` with autogenerated notes.

Notes and gotchas:
- Architecture: currently builds for `linux/amd64` only. Adjust `platforms` if you need multi-arch.
- Input version must be plain semver (e.g., `1.2.3`), not `v1.2.3`.
- The artifact retention is short (1 day) to avoid stale reuse; the image is built once and then retagged/pushed in the separate job.

---

### More documentation
You can find more documentation [here](./doc/README.md)

### Crypto
IKO uses AES encryption for config storage of connectors. 
Please generate a Base64 key in the env var IKO_CRYPTO_KEY via the .env file for local development.

Kotlin notebook code helps run pieces of code or just ask AI.
```Kotlin
fun generateBase64AesKey(keySize: Int = 256): String {
    val keyGen = KeyGenerator.getInstance("AES")
    keyGen.init(keySize, SecureRandom())
    val secretKey: SecretKey = keyGen.generateKey()
    return Base64.getEncoder().encodeToString(secretKey.encoded)
}

fun main() {
    val base64Key = generateBase64AesKey()
    println("Generated AES key (Base64): $base64Key")
}
main()
```
