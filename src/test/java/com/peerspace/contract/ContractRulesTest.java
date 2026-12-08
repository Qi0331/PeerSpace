package com.peerspace.contract;
import static com.peerspace.contract.Contracts.*;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;

class ContractRulesTest {
    @Test void previewMetadataLimits() {
        assertTrue(ContractRules.previewImageAllowed(MAX_PREVIEW_SOURCE_BYTES, 4000, 4000));
        assertFalse(ContractRules.previewImageAllowed(MAX_PREVIEW_SOURCE_BYTES + 1, 100, 100));
        assertFalse(ContractRules.previewImageAllowed(1, 8193, 1));
        assertFalse(ContractRules.previewImageAllowed(1, 4001, 4000));
        assertFalse(ContractRules.previewImageAllowed(1, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertFalse(ContractRules.previewImageAllowed(0, 1, 1));
        assertFalse(ContractRules.previewImageAllowed(1, 0, 1));
    }
    @Test void blocks() {
        assertEquals(0, ContractRules.blockCount(0));
        assertEquals(2, ContractRules.blockCount(BLOCK_BYTES + 1L));
        assertEquals(1, ContractRules.blockSize(BLOCK_BYTES + 1L, 1));
        assertThrows(IllegalArgumentException.class, () -> ContractRules.blockSize(0, 0));
    }
    @Test void paths() {
        ContractRules.requireRelativePath("资料/Main.java");
        for (String path : List.of("../x", "/x", "C:/x", "a\\b", "a//b", "a/./b", "NUL.txt", "x. "))
            assertThrows(IllegalArgumentException.class, () -> ContractRules.requireRelativePath(path));
    }
    @Test void revisionStable() {
        var id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var hash = ContractRules.sha256(new byte[0]);
        var a = new Entry("a.txt", EntryKind.FILE, 0, 0, hash, List.of());
        var b = new Entry("b", EntryKind.DIRECTORY, 0, 0, null, List.of());
        var m1 = new Manifest(id,"root",true,"",List.of(a,b));
        var m2 = new Manifest(id,"root",true,"",List.of(b,a));
        assertEquals(ContractRules.revision(m1),ContractRules.revision(m2));
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",hash);
    }
    @Test void terminalStates() {
        assertTrue(ContractRules.terminal(TransferState.CONFLICT));
        assertFalse(ContractRules.terminal(TransferState.INTERRUPTED));
    }
}
