package com.peerspace.ui.resource;

import static com.peerspace.contract.Contracts.*;
import static com.peerspace.resource.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import com.peerspace.resource.TestFixtures.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResourceActionsTest {
    @TempDir Path temp;
    AppContext context(Node node) { return new AppContext(node.devices, node.transfers, node.shares, sync(), null, node.store); }
    void approve(Node node) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) { var answer = node.answers.poll(); if (answer != null) { answer.complete(true); return; } Thread.sleep(10); }
        throw new AssertionError("approval not requested");
    }
    @Test void resourceDownloadUsesBAndNeverOverwritesExistingFile() throws Exception {
        var shared = Files.writeString(temp.resolve("报告.txt"), "source"); var downloads = Files.createDirectory(temp.resolve("downloads"));
        Files.writeString(downloads.resolve("报告.txt"), "existing");
        try (var node = new Node(downloads); var actions = new ResourceActions(context(node))) {
            node.shares.start(); var info = await(node.shares.publish(shared)); node.transfers.remoteManifest = await(node.transfers.scan(info.id(), shared));
            var result = actions.download(PEER, info.id()); approve(node); UUID id = await(result);
            var spec = node.transfers.downloads.getFirst(); assertEquals(id, spec.id()); assertEquals(TransferKind.RESOURCE, spec.kind());
            assertEquals(downloads, spec.destinationRoot()); assertEquals("报告 (1).txt", spec.files().getFirst().targetPath());
            assertNull(spec.files().getFirst().baseSha256()); assertTrue(spec.files().getFirst().reuseBlocks().isEmpty());
            assertEquals("existing", Files.readString(downloads.resolve("报告.txt"))); assertFalse(Files.exists(downloads.resolve("报告 (1).txt")));
            var second = actions.download(PEER, info.id()); approve(node); await(second);
            assertEquals("报告 (2).txt", node.transfers.downloads.getLast().files().getFirst().targetPath());
        }
    }
    @Test void folderDownloadPreservesEmptyDirectoriesAndRelativePathsInPlan() throws Exception {
        var folder = Files.createDirectory(temp.resolve("资料")); Files.createDirectories(folder.resolve("子目录/空目录")); Files.writeString(folder.resolve("子目录/a.txt"), "abc");
        var downloads = Files.createDirectory(temp.resolve("downloads")); Files.createDirectory(downloads.resolve("资料"));
        try (var node = new Node(downloads); var actions = new ResourceActions(context(node))) {
            node.shares.start(); var resource = await(node.shares.publish(folder)); node.transfers.remoteManifest = await(node.transfers.scan(resource.id(), folder));
            var result = actions.download(PEER, resource.id()); approve(node); await(result);
            var spec = node.transfers.downloads.getFirst(); assertEquals(downloads.resolve("资料 (1)"), spec.destinationRoot());
            assertFalse(Files.exists(spec.destinationRoot())); assertTrue(spec.createDirectories());
            assertEquals("子目录/a.txt", spec.files().getFirst().targetPath());
            assertTrue(spec.manifest().entries().stream().anyMatch(e -> e.path().equals("子目录/空目录") && e.kind() == EntryKind.DIRECTORY));
        }
    }
    @Test void refusalAndInvalidManifestDoNotStartDownloads() throws Exception {
        var file = Files.writeString(temp.resolve("data.txt"), "data");
        try (var node = new Node(temp.resolve("download")); var actions = new ResourceActions(context(node))) {
            node.shares.start(); var info = await(node.shares.publish(file));
            var result = actions.download(PEER, info.id()); approve(node);
            assertThrows(ExecutionException.class, () -> await(result)); assertTrue(node.transfers.downloads.isEmpty());
        }
    }
    @Test void closedControllerDoesNotStartNewWork() throws Exception {
        try (var node = new Node(temp); var actions = new ResourceActions(context(node))) {
            node.shares.start(); actions.close(); assertThrows(ExecutionException.class, () -> await(actions.download(PEER, UUID.randomUUID())));
            assertTrue(node.transfers.downloads.isEmpty());
        }
    }
}
