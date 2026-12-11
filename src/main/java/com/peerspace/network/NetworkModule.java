package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import java.nio.file.Path;
import java.util.Objects;

/** Public network factory; construction registers handlers but starts no listeners. */
public final class NetworkModule {
    private NetworkModule() {}
    public static Network create(StateStore store, ApprovalService approval, Path dataDir, int tcpPort, boolean discoveryEnabled) {
        Objects.requireNonNull(store); Objects.requireNonNull(approval); Objects.requireNonNull(dataDir);
        if (!dataDir.isAbsolute() || tcpPort < 1 || tcpPort > 65535) throw new IllegalArgumentException("Invalid network configuration");
        return new NetworkNode(store, approval, tcpPort, discoveryEnabled);
    }
}
