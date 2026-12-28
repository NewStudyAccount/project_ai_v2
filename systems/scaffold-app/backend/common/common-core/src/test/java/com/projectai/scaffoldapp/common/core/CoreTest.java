package com.projectai.scaffoldapp.common.core;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import com.projectai.scaffoldapp.common.core.security.TokenClaims;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @Test void validatesIdentifiersAndVersions() {
        assertEquals(202612270905030042L, Problem.localId("202612270905030042"));
        for (String invalid : new String[]{null, "1", "012345678901234567", "2e17"}) {
            assertEquals(400, assertThrows(Problem.class, () -> Problem.localId(invalid)).status);
        }
        assertEquals(428, assertThrows(Problem.class, () -> Problem.match(null, 1)).status);
        assertEquals(412, assertThrows(Problem.class, () -> Problem.match("1", 1)).status);
        Problem.match("\"1\"", 1);
    }

    @Test void claimsDoNotExposeMutableSetsOrCredentials() {
        var values = new HashSet<>(Set.of("value"));
        var token = new TokenClaims("sensitive", "iss", "sub", "jti", "client", values, values, Instant.EPOCH);
        values.clear();
        assertEquals(Set.of("value"), token.audience());
        assertEquals(Set.of("value"), token.scopes());
        assertThrows(UnsupportedOperationException.class, token.audience()::clear);
        assertThrows(UnsupportedOperationException.class, token.scopes()::clear);
        assertFalse(token.toString().contains("sensitive"));
    }
}
