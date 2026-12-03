/**
 * Central configuration for the e2e suite.
 *
 * Values default to the local `docker-compose-e2e.yaml` published ports and can
 * be overridden via environment variables for CI.
 */

export const APP_BASE_URL = process.env.E2E_BASE_URL ?? "http://localhost:8080";
