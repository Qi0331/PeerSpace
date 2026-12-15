package com.peerspace.resource;

import com.peerspace.contract.Contracts.*;

/** D's public factory, constructed by A before network startup. */
public final class ShareModule {
    private ShareModule() {}
    public static ShareService create(RpcClient rpc, RpcRouter router, Codec codec,
            DeviceService devices, TransferService transfers, SourceRegistry sources,
            StateStore store, ApprovalService approval) {
        return new ShareServiceImpl(rpc, router, codec, devices, transfers, sources, store, approval);
    }
}
