package com.peerspace.ui.shell;

import com.peerspace.contract.Contracts.ApprovalService;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javafx.application.Platform;

/** One application-wide approval queue; A constructs this factory on the FX thread. */
public final class ApprovalModule {
    private static final Set<ApprovalQueue> QUEUES = ConcurrentHashMap.newKeySet();
    private ApprovalModule() {}
    public static ApprovalService create() {
        if (!Platform.isFxApplicationThread()) throw new IllegalStateException("请在 JavaFX 线程创建审批服务");
        var queue = new ApprovalQueue(); QUEUES.add(queue); return queue;
    }
    static void closeAll() { QUEUES.forEach(ApprovalQueue::close); QUEUES.clear(); }
}
