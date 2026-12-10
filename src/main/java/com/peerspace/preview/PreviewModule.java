package com.peerspace.preview;

import com.peerspace.contract.Contracts.*;

/** Factory used by A's application assembly; no network listener is started here. */
public final class PreviewModule {
    private PreviewModule() {}

    public static PreviewService create(RpcClient rpc, RpcRouter router, Codec codec, SourceRegistry sources) {
        return new PreviewServiceImpl(rpc, router, codec, sources);
    }
}
