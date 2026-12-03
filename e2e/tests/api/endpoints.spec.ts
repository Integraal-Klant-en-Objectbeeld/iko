import { expect, test } from "../../fixtures/api-token";

/**
 * Public REST API: `/endpoints/{connector}/{config}/{operation}`.
 *
 * Drives the seeded `e2e-brp` connector (instance `e2e-brp-instance`, operation
 * `Personen`) which POSTs a RaadpleegMetBurgerservicenummer search to the BRP
 * personen mock. Authentication is disabled, so the call needs no token.
 */

const ENDPOINT_PATH = "/endpoints/e2e-brp/e2e-brp-instance/Personen";

test.describe("Public API: /endpoints", () => {
    test("call without token returns 200 with a payload from the BRP mock", async ({
        apiContext,
    }) => {
        const res = await apiContext.get(ENDPOINT_PATH);
        expect(res.status(), await res.text()).toBe(200);

        const body = await res.json();
        expect(body).toHaveProperty("type", "RaadpleegMetBurgerservicenummer");
        expect(Array.isArray(body.personen)).toBe(true);
    });
});
