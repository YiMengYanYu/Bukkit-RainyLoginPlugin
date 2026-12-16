package com.rainy.login.auth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthStateServiceTest {

    @Test
    void unknownPlayersFailClosedAndJoinStartsProtected() {
        AuthStateService states = new AuthStateService();
        UUID uuid = UUID.randomUUID();
        assertFalse(states.isAuthenticated(uuid));
        assertNull(states.state(uuid));

        PlayerSession session = states.beginJoin(uuid, "127.0.0.1");
        assertEquals(AuthState.AUTHENTICATING, session.state());
        assertFalse(states.isAuthenticated(uuid));

        assertTrue(states.setState(uuid, session.generation(), AuthState.AUTHENTICATED));
        assertTrue(states.isAuthenticated(uuid));
        assertTrue(states.remove(uuid, session.generation()) != null);
        assertFalse(states.isAuthenticated(uuid));
    }

    @Test
    void oldGenerationCallbacksCannotAffectReconnectedPlayer() {
        AuthStateService states = new AuthStateService();
        UUID uuid = UUID.randomUUID();
        PlayerSession first = states.beginJoin(uuid, "127.0.0.1");
        int token = states.beginOperation(uuid, first.generation(), AuthState.AUTHENTICATING);
        assertTrue(token > 0);

        PlayerSession second = states.beginJoin(uuid, "127.0.0.1");
        assertFalse(states.setState(uuid, first.generation(), AuthState.AUTHENTICATED));
        assertFalse(states.isOperationValid(uuid, first.generation(), token));
        assertFalse(states.finishOperation(uuid, first.generation(), token));
        assertNull(states.remove(uuid, first.generation()));
        assertTrue(states.setState(uuid, second.generation(), AuthState.UNAUTHENTICATED));
        assertEquals(AuthState.UNAUTHENTICATED, states.state(uuid));
    }

    @Test
    void onlyOneOperationCanRunAndCancellationInvalidatesOldToken() {
        AuthStateService states = new AuthStateService();
        UUID uuid = UUID.randomUUID();
        PlayerSession session = states.beginJoin(uuid, "127.0.0.1");
        long generation = session.generation();
        assertTrue(states.setState(uuid, generation, AuthState.UNAUTHENTICATED));

        int first = states.beginOperation(uuid, generation, AuthState.UNAUTHENTICATED);
        assertTrue(first > 0);
        assertEquals(-1, states.beginOperation(uuid, generation, AuthState.UNAUTHENTICATED));

        states.cancelOperations(uuid, generation);
        assertFalse(states.isOperationValid(uuid, generation, first));
        int second = states.beginOperation(uuid, generation, AuthState.UNAUTHENTICATED);
        assertTrue(second > first);
        assertFalse(states.finishOperation(uuid, generation, first));
        assertTrue(states.isOperationValid(uuid, generation, second));
        assertTrue(states.finishOperation(uuid, generation, second));

        assertFalse(states.setState(uuid, generation, AuthState.AUTHENTICATING, AuthState.AUTHENTICATED),
                "当前状态不匹配时 CAS 必须失败");
        assertEquals(AuthState.UNAUTHENTICATED, states.state(uuid));
    }
}
