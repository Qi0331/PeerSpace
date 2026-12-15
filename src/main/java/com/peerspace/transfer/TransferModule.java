package com.peerspace.transfer;

import com.peerspace.contract.Contracts.*;
import java.nio.file.Path;

/** B-owned factory. Construction registers handlers; start performs recovery. */
public final class TransferModule {
    private TransferModule() {}

    public static TransferService create(RpcClient rpc, RpcRouter router, Codec codec,
            DeviceService devices, SourceRegistry sources, StateStore store,
            ApprovalService approval, Path dataDir) {
        return new TransferEngine(rpc, router, codec, devices, sources, store, approval, dataDir);
    }
}
