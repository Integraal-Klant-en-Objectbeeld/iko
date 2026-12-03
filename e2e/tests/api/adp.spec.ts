import { expect, test } from "../../fixtures/api-token";

/**
 * Public REST API: `/aggregated-data-profiles/{name}`.
 *
 * The seeded `e2e-brp-personen` profile aggregates the single `e2e-brp` BRP
 * endpoint and passes the mock envelope through unchanged ('.'). Authentication
 * is disabled, so the call needs no token.
 */

const ADP_PATH = "/aggregated-data-profiles/e2e-brp-personen";

test.describe("Public API: /aggregated-data-profiles", () => {
    test("call without token returns 200 with data sourced from the BRP mock", async ({
        apiContext,
    }) => {
        const res = await apiContext.get(ADP_PATH);
        expect(res.status(), await res.text()).toBe(200);

        const serialized = JSON.stringify(await res.json());
        expect(serialized).toContain("RaadpleegMetBurgerservicenummer");
        expect(serialized).toContain("personen");
    });
});
