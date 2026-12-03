import { defineConfig, devices } from "@playwright/test";
import { APP_BASE_URL } from "./fixtures/env";

/**
 * Playwright configuration for the IKO e2e suite.
 *
 * The full stack (app + Postgres + Redis) is owned by `docker-compose-e2e.yaml`;
 * CI brings it up and gates on the actuator readiness probe before invoking
 * `playwright test`. Authentication is disabled, so no login setup is needed.
 */
export default defineConfig({
    testDir: "tests",
    fullyParallel: true,
    forbidOnly: !!process.env.CI,
    retries: process.env.CI ? 1 : 0,
    workers: process.env.CI ? 1 : undefined,
    reporter: [["html", { outputFolder: "playwright-report", open: "never" }]],
    use: {
        baseURL: APP_BASE_URL,
        trace: "on-first-retry",
        screenshot: "on",
        video: "retain-on-failure",
    },
    projects: [
        {
            name: "chromium",
            testMatch: /admin\/.*\.spec\.ts/,
            use: { ...devices["Desktop Chrome"] },
        },
        {
            name: "api",
            testMatch: /api\/.*\.spec\.ts/,
        },
    ],
});
