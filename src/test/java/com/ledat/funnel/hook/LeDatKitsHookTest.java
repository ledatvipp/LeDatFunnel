package com.ledat.funnel.hook;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LeDatKitsHookTest {

    @Test
    void filtersExpectedNonErrorFailureCodesAndKeepsRealErrors() {
        assertNull(LeDatKitsHook.resolveFrictionKey("NO_PERMISSION"));
        assertNull(LeDatKitsHook.resolveFrictionKey("cooldown"));
        assertNull(LeDatKitsHook.resolveFrictionKey(" RATE_LIMITED "));

        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey("DELIVERY_FAILED"));
        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey("COMMAND_FAILED"));
        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey("STORAGE_UNAVAILABLE"));
        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey("MAILBOX_FULL"));
        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey("INTERNAL_ERROR"));
        assertEquals("friction:kit_claim_fail", LeDatKitsHook.resolveFrictionKey(null));
    }
}
