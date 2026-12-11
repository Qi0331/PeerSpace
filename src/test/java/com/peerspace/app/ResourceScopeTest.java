package com.peerspace.app;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ResourceScopeTest {
    @Test void closesAllInReverseEvenAfterFailure() throws Exception {
        var calls = new ArrayList<Integer>();
        var scope = new ResourceScope();
        scope.own(() -> { calls.add(1); throw new Exception("first"); });
        scope.own(() -> { calls.add(2); throw new Exception("second"); });
        scope.own(() -> calls.add(3));
        Exception error = assertThrows(Exception.class, scope::close);
        assertEquals("second", error.getMessage());
        assertEquals(1, error.getSuppressed().length);
        assertEquals(List.of(3, 2, 1), calls);
        scope.close();
        assertThrows(IllegalStateException.class, () -> scope.own(() -> {}));
    }
}
