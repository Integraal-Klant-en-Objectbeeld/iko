# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

IKO (Integraal Klant & Objectbeeld) is a Kotlin/Spring Boot application that aggregates data from external systems via Apache Camel connectors. It provides an admin UI (Thymeleaf + HTMX + IBM Carbon Design System) and REST APIs secured with OAuth2/JWT (Keycloak).

**Stack:** Kotlin 2.4, Spring Boot 4.2.x (Spring Framework 7, Spring Security 7, Hibernate 7, Tomcat 11), JDK 21, Apache Camel 4.22.x LTS, PostgreSQL, Redis, Flyway.

## Build & Test Commands

```bash
./gradlew build                # Build the application JAR
./gradlew test                 # Run unit tests (excludes @Tag("integration"))
./gradlew integrationTest      # Run integration tests (requires Docker Compose stack)
./gradlew check                # Run both unit + integration tests
./gradlew bootRun              # Run app locally (reads .env via Dotenv plugin)
./gradlew spotlessApply        # Auto-format code (ktlint + license headers + prettier)
./gradlew spotlessCheck        # Check formatting without modifying
```

**Local setup:** Copy `.env.template` to `.env`, generate `IKO_CRYPTO_KEY` (Base64 AES-256 key), add `127.0.0.1 keycloak` to `/etc/hosts`, then `docker compose up -d` and `./gradlew bootRun`.

**Running a single test:** `./gradlew test --tests "com.ritense.iko.SomeTestClass.someTestMethod"`

## Architecture

### Source layout (`src/main/kotlin/com/ritense/iko/`)

- **aggregateddataprofile/** — Core domain: data profiles that aggregate data from multiple external sources via connectors. Contains domain models (`AggregatedDataProfile`, `Relation`, `Roles`, `Transform`), services, repositories, Camel processors (`AggregatedDataProfileRoute`, `AggregatedDataProfileRouteBuilder`, `AuthRoute`), aggregation strategies (`MapAggregator`, `PairAggregator`), and serializers.
- **connectors/** — Connector management: `Connector` (route template), `ConnectorInstance` (deployed config with encrypted credentials), `ConnectorEndpoint` (operations), and `ConnectorEndpointRole` (RBAC). Configurations encrypted at rest (AES-GCM via `crypto/`).
- **crypto/** — AES-GCM encryption service and JPA `AttributeConverter` for transparent column encryption. Key provided via `IKO_CRYPTO_KEY` env var.
- **cache/** — Redis caching layer with `CacheService`, `CacheProcessor` (Camel integration), and domain types (`CacheEntry`, `CacheSettings`, `Cacheable`).
- **mvc/** — Spring MVC layer:
  - **controller/** — `AggregatedDataProfileController` (CRUD + relations + cache eviction), `ConnectorController` (connectors + instances + endpoints + roles + config), `HomeController`, `TestController` (debug/trace).
  - **model/** — Request/response DTOs and form objects. Never exposes JPA entities.
  - **model/validation/** — Custom validators: `UniqueAggregatedDataProfile`, `UniqueRelation`, `ValidTransform` (JQ expression validation).
- **security/** — `SecurityConfig` with two ordered filter chains: API (JWT) and admin UI (OAuth2/OIDC). Actuator is not behind a chain (see below). `SecurityContextHelper` for role utilities.
- **camel/** — Camel framework: `RestConfigurationRoute`, `GlobalErrorHandlerConfiguration`, `ErrorHelper`, `IkoConstants`, `IkoRouteHelper`.
- **json/** — Custom Jackson serializers.

### Key patterns

- **Dual auth:** OAuth2 login flow for admin panel (session-based), JWT tokens for API access (stateless). Two security filter chains ordered by specificity (API > admin).
- **Jackson split:** Spring Boot/MVC use Jackson 3 (`tools.jackson`); `spring.jackson.*` configures only that Jackson 3 mapper. Camel, JQ, cache and trace code use an IKO-owned Jackson 2 (`com.fasterxml.jackson`) `ObjectMapper` bean defined in `ApplicationConfig` (Kotlin module, `Pageable` serializers, UTC date format); change that bean, not `spring.jackson.*`, for the Camel data path.
- **Camel integration:** External systems are integrated via Apache Camel routes. Connector code is YAML-based Camel route definitions stored in the `Connector.connectorCode` column. Routes are built programmatically by `AggregatedDataProfileRouteBuilder`. Credentials are AES-GCM encrypted in PostgreSQL.
- **JQ transformations:** All data mapping between endpoints uses JQ 1.6 expressions (`net.thisptr.jackson.jq`). Endpoint transforms map parent data to endpoint parameters; result transforms shape the final output. Validated at entity construction time.
- **Hierarchical relations:** Relations form a tree structure (parent-child via `sourceId`). Cascade delete removes all descendants. The aggregation output uses `left`/`right` structure for combining parent and relation data.
- **Server-rendered UI:** Thymeleaf templates with HTMX for partial updates. Full pages under `templates/pages/`, fragments for HTMX swaps under `templates/fragments/`. Uses IBM Carbon Design System web components and CSS.
- **Database migrations:** Flyway scripts in `src/main/resources/db/migration/`, versioned as `Vyyyy.MM.DD.n__description.sql`.

### Domain model summary

- **AggregatedDataProfile** — Core entity: links a connector instance + endpoint, optional JQ transforms, roles for access control, cache settings, and a tree of relations.
- **Relation** — Child data source within a profile. Has its own connector instance + endpoint, JQ transforms, cache settings. Nested via `sourceId`.
- **Connector** — Template defining a Camel route (YAML). Has many endpoints and instances.
- **ConnectorInstance** — Deployed connector with encrypted `config` map (host, token, secrets).
- **ConnectorEndpoint** — Named operation within a connector (e.g., `zaak_list`, `personen`).
- **ConnectorEndpointRole** — Maps a role to an endpoint+instance pair for RBAC.

### Camel constants (`IkoConstants.kt`)

Key headers and variables used throughout Camel routes:
- `adp_profileName` — Profile name header for route lookup.
- `containerParam` — Container parameter header.
- `adp_endpointTransformContext` — Context for JQ endpoint transforms.
- `correlationId`, `iko_trace_id` — Tracing variables.

### Security filter chains

1. **API** (`/endpoints/**`, `/aggregated-data-profiles/**`): JWT bearer tokens. Authorities from `resource_access.iko.roles` claim. Spring Security 7 also adds a `FACTOR_BEARER` authority to every JWT-authenticated user; ignore `FACTOR_*` authorities when checking roles.
2. **Admin UI** (`/admin/**`): OAuth2/OIDC via Keycloak. Requires at least one configured admin authority (`iko.security.admin.authorities`); roles are read from the OIDC ID token claim configured via `iko.security.admin.rolesClaim`. CSRF is enforced via `CookieCsrfTokenRepository` (non-HttpOnly `XSRF-TOKEN` cookie + `X-XSRF-TOKEN` header), with an `htmx:configRequest` listener in `layout-internal.html` attaching the header to every mutating request. The `_csrf` form parameter is also accepted (used by the logout form). Both `JSESSIONID` and `XSRF-TOKEN` are issued with `SameSite=Lax`; their `Secure` flag is driven by the `SERVER_SERVLET_SESSION_COOKIE_SECURE` env var (false for local HTTP, true for HTTPS deployments). `server.request.header.forwarded.strategy: framework` lets Spring honour `X-Forwarded-Proto` from the ingress.

**Actuator** has no security chain. It runs on the separate management port (9090) with `management.endpoints.access.default: none`; only `health`, `info` and `prometheus` are exposed, read-only and reachable without authentication (other endpoints are not served). This is intentional: protection comes from keeping port 9090 internal (never exposed via ingress), not from Spring Security. `SecurityChainsIntegrationTest` records this behaviour.

## Coding Conventions

- **Visibility:** Use `internal` instead of `public` for Spring components (controllers, services, configs). Spring classpath scanning still detects them.
- **Injection:** Constructor injection only (no `@Autowired`). Dependencies as `val` constructor parameters.
- **DTOs:** Separate request/response data classes; never expose JPA entities directly from controllers.
- **Transactions:** `@Transactional(readOnly = true)` for queries, `@Transactional` for mutations. OSIV is disabled.
- **Configuration:** Use `@ConfigurationProperties` with validation, not scattered `@Value` annotations.
- **Formatting:** Spotless enforces ktlint, prettier (HTML/CSS), and EUPL v1.2 license headers on all source files. Run `./gradlew spotlessApply` before committing.
- **No trailing blank lines** in any file.
- **Logging:** Use `kotlin-logging` (`io.github.oshai`) with lazy lambdas, never `println`.
- **JQ expressions:** Validated at entity construction. Use JQ 1.6 syntax. Single expressions return single results; array expressions cause batch execution of the relation.
- **Error handling:** Domain errors via sealed classes (`AggregatedDomainError`, `ConnectorDomainError`). Custom exceptions (`EndpointValidationFailed`, `AggregatedProfileNotFound`). Global Camel error handler for route exceptions.

## Testing

- Unit tests: standard JUnit 5, no special tag. Run with `./gradlew test`.
- Integration tests: tagged with `@Tag("integration")`. Require Docker Compose (`docker-compose-integration-test.yaml` is auto-started by Gradle). Run with `./gradlew integrationTest`.
- HTTP mocking: uses `MockWebServer` (`mockwebserver3`, builder-style `MockResponse`) for simulating external HTTP endpoints. Custom `MockWebServerExtension` JUnit 5 extension available.
- Use `@SpringBootTest(webEnvironment = RANDOM_PORT)` for integration tests. Extend `BaseIntegrationTest` for common setup.
- Test config in `src/test/resources/application-test.yml` (separate DB/Redis ports, Camel tracing enabled, test crypto key).

## Frontend

- **Templates:** Thymeleaf with layout dialect. Master layout: `templates/layout-internal.html`.
- **HTMX:** Progressive enhancement; pages must work without JS. Controllers return fragments when `HX-Request: true` header is present, full pages otherwise.
- **Carbon Design System:** Use `cds-*` web components and Carbon CSS grid/spacing tokens. Avoid hardcoded pixel values; use `var(--cds-spacing-*)`.
- **Static assets:** served from `src/main/resources/static/` at `/assets/**`.
- **Ace editor:** Integrated for connector code / JQ / JSON editing (`js/editor-init.js`, vendored `js/ace/`). Mounts on `[data-ace]` elements; configured for strict CSP (`useStrictCSP`, no eval, `worker-src 'self'`); editor CSS served via `css/ace-editor.css`.
- **Content-Security-Policy:** The admin chain (`/admin/**`) enforces a nonce-based CSP via `CspNonceFilter`. `script-src` is strict (`'nonce-..' 'strict-dynamic'`, no `unsafe-eval`/`unsafe-inline`); `style-src` keeps `'unsafe-inline'` because Carbon (Lit) web components apply dynamic inline style attributes. Every `<script>` carries `th:attr="nonce=${cspNonce}"`. No inline `hx-on`/`onclick`/`hx-vals="js:"`; admin JS lives in `js/admin-ui.js` with `htmx.config.allowEval=false`. (Client-side JQ Wasm preview was removed.)

## Key Dependencies

- **Spring Boot 4.2.x:** `spring-boot-starter-webmvc`, `spring-boot-starter-validation`; `jackson-module-kotlin` for both Jackson 2 (`com.fasterxml`) and Jackson 3 (`tools.jackson`).
- **Apache Camel 4.22.x LTS** (via `camel-spring-boot-bom`): `camel-spring-boot`, `camel-yaml-dsl`, `camel-http`, `camel-rest`, `camel-jq`, `camel-jackson`, `camel-xml-jaxb`.
- **Security:** `spring-boot-starter-security-oauth2-client`, `spring-boot-starter-security-oauth2-resource-server`, `jjwt-api`/`jjwt-impl`/`jjwt-jackson`.
- **Database:** `postgresql`, `spring-boot-starter-flyway`, `flyway-database-postgresql`, `spring-boot-starter-data-jpa`.
- **Cache:** `spring-boot-starter-data-redis`, `jedis`.
- **Frontend:** `spring-boot-starter-thymeleaf`, `thymeleaf-layout-dialect`.
- **Observability:** `spring-boot-starter-actuator`, `micrometer-registry-prometheus`.
- **Logging:** `kotlin-logging-jvm` (`io.github.oshai`).
- **Testing:** per-technology test starters `spring-boot-starter-webmvc-test` and `spring-boot-starter-security-test`, `camel-test-spring-junit6`, `mockwebserver3` (okhttp3).
