package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Thread-safe registration and dispatch of contract operations. */
final class Router implements RpcRouter {
    private final ConcurrentMap<Op, RpcHandler> handlers = new ConcurrentHashMap<>();

    @Override public void register(Op op, RpcHandler handler) {
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(handler, "handler");
        if (handlers.putIfAbsent(op, handler) != null)
            throw new IllegalStateException("Handler already registered for " + op);
    }

    RpcReply dispatch(Op op, RpcContext context, String body) throws IOException {
        RpcHandler handler = handlers.get(op);
        if (handler == null) throw new RpcFailure(ErrorCode.NOT_FOUND, "No handler for " + op);
        return Objects.requireNonNull(handler.handle(context, body), "handler reply");
    }
}
