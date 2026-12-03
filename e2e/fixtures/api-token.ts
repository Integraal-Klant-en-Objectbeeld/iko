import { test as base, type APIRequestContext } from "@playwright/test";
import { APP_BASE_URL } from "./env";

type ApiFixtures = {
    /** APIRequestContext against the app; authentication is disabled. */
    apiContext: APIRequestContext;
};

export const test = base.extend<ApiFixtures>({
    apiContext: async ({ playwright }, use) => {
        const context = await playwright.request.newContext({
            baseURL: APP_BASE_URL,
        });
        await use(context);
        await context.dispose();
    },
});

export { expect } from "@playwright/test";
