import { test, expect } from "@playwright/test";

test.describe("Admin UI without authentication", () => {
    test("/admin is reachable without logging in", async ({ page }) => {
        await page.goto("/admin");

        await expect(page).toHaveURL(/\/admin/);
        await expect(page.locator(".header-user-name")).toContainText(
            "Anonymous",
        );
        await expect(page.locator("#logout-link")).toHaveCount(0);
    });
});
