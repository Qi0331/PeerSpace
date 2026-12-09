package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Dispatches only to explicitly registered source owners; it never opens paths itself. */
public final class SourceRegistryImpl implements SourceRegistry {
    private final ConcurrentMap<SourceKind, SourceResolver> resolvers = new ConcurrentHashMap<>();

    public SourceRegistryImpl() {}

    @Override public void register(SourceKind kind, SourceResolver resolver) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(resolver, "resolver");
        if (resolvers.putIfAbsent(kind, resolver) != null)
            throw new IllegalStateException("Resolver already registered for " + kind);
    }

    @Override public Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException {
        Objects.requireNonNull(remote, "remote");
        Objects.requireNonNull(ref, "ref");
        if (ref.kind() == null || ref.id() == null || ref.token() == null || ref.token().isBlank())
            return Optional.empty();
        SourceResolver resolver = resolvers.get(ref.kind());
        return resolver == null ? Optional.empty() : Objects.requireNonNull(resolver.resolve(remote, ref));
    }
}
