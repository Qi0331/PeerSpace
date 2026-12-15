package com.peerspace.sync;

import com.peerspace.contract.Contracts.Codec;
import com.peerspace.contract.Contracts.DeviceService;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.TransferService;

/**
 * C 的同步工厂（AGENTS.md 3.2 的固定签名）。
 *
 * <pre>SyncService create(DeviceService devices, TransferService transfers,
 *                     ShareService shares, Codec codec, StateStore store)</pre>
 *
 * <p>只通过公共契约接口依赖 A 的 {@code DeviceService}/{@code Codec}、B 的 {@code TransferService}
 * 与 D 的 {@code ShareService}，不引用任何模块的内部实现类，因此不会形成循环依赖。
 * 工厂不启动后台调度；由 A 在组装完成后调用 {@code start()}。
 */
public final class SyncModule {

    private SyncModule() {}

    public static SyncService create(DeviceService devices, TransferService transfers, ShareService shares,
            Codec codec, StateStore store) {
        return new SyncServiceImpl(devices, transfers, shares, codec, store);
    }
}
