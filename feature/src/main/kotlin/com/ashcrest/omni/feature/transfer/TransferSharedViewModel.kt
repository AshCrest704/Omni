package com.ashcrest.omni.feature.transfer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/**
 * 传输相关页面共用的 [TransferViewModel]（Activity 作用域）。
 *
 * ## 为什么不能各页各自 `hiltViewModel()`
 *
 * `NavDisplay` 给每个路由条目一个独立的 ViewModelStore，所以二级页里的
 * `hiltViewModel()` 拿到的是**另一个** TransferViewModel：进入「二维码配对」页时
 * 会新建实例、把 `init` 整个再跑一遍（读设置、启动一路新的 mDNS 发现、
 * 生成配对码、枚举网卡拿本机 IP、建同步目录…）。这些都在主线程上，
 * 于是点左上角进二维码页会明显卡一下，还会多出一路重复的设备发现。
 *
 * 统一取 Activity 上的同一个实例后：
 * - 进入二维码 / 传输历史页不再重新初始化，配对码与本机地址立刻可用
 * - 不会重复启动 mDNS 发现
 * - 二维码页选中的配对码 / 应用仍走 [TransferPairingRelay] / [TransferAppPickRelay]，
 *   但收件人就是同一个 ViewModel，返回主页状态一致
 */
@Composable
internal fun sharedTransferViewModel(): TransferViewModel {
    val activity = LocalContext.current as? ComponentActivity
    return if (activity != null) {
        hiltViewModel(viewModelStoreOwner = activity)
    } else {
        // 预览等非 Activity 环境退化为普通作用域
        hiltViewModel()
    }
}
