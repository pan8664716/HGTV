// SPDX-License-Identifier: GPL-3.0-only
@file:JvmName("MainActivityPlaybackKt")
@file:JvmMultifileClass
package com.hgtv.star.tv

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.player.uiKernel
import com.hgtv.star.shared.compat.hasInternet
import com.hgtv.star.shared.compat.isMeteredConnection

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.*
import android.widget.*
import com.hgtv.star.player.api.MediaItem
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.api.Player
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.ui.AspectRatioFrameLayout
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.core.*
import com.hgtv.star.shared.data.WatchProgress
import com.hgtv.star.shared.data.PlaybackCapability
import com.hgtv.star.shared.data.AppRuntime
import com.hgtv.star.shared.compat.setVectorIcon
import com.hgtv.star.tv.player.PlaybackMenu
import com.hgtv.star.shared.media.MediaSessionHost
import com.hgtv.star.player.host.KernelOption
import com.hgtv.star.shared.player.PlayerKernels
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.architecture.network
import com.hgtv.star.shared.debug.NetSpeed
import com.hgtv.star.shell.R
import kotlin.math.abs
import com.hgtv.star.shared.player.session.PlaybackBinding

fun TvMainActivity.showPlayerKernelPicker(anchor: TextView,inPlayer: Boolean) {
    showPlayerKernelPickerNow(anchor,inPlayer)
}

private fun TvMainActivity.showPlayerKernelPickerNow(anchor: TextView,inPlayer: Boolean) {
    val options=uiKernel.localOptions(this)
    if(options.isEmpty()) {
        showHint("没有可用的播放内核")
        return
    }
    val labels=options.map { option ->
        val state=when {
            !option.compatible -> "不支持"
            option.installed -> if(option.id==library.playerKernel.id) "当前" else "已安装"
            else -> "未安装"
        }
        "${option.label}  ·  $state"
    }
    tvTools.choose("播放内核",labels,anchor,{ index ->
        val option=options[index]
        when {
            !option.compatible -> showHint(option.incompatibility ?: "当前设备不支持这个内核")
            option.installed -> selectPlayerKernel(option,anchor,inPlayer)
            else -> showHint("这个内核还没有安装")
        }
    })
}

internal fun TvMainActivity.selectPlayerKernel(option: KernelOption,anchor: TextView?,inPlayer: Boolean) {
    val selected=PlayerKernel(option.id,option.label)
    if(selected.id==library.playerKernel.id) return
    // 用户重新选内核：清掉播放期回退的「本会话强制 Exo」，否则选了插件也还会走 Exo。
    kernelFallbackUsed=false
    forceExoForSession=false
    val previous=library.playerKernel
    library.playerKernel=selected
    if(anchor!=null && anchor.tag!="playback-settings") anchor.text="播放内核  ·  ${selected.label}"
    if(inPlayer && (screen=="player" || screen=="recommend")) {
        val old=player
        if(old==null) {
            playEpisode(episodeIndex,currentPosition(),requestedAutoplay)
            return
        }
        // 顺序切换（mpv / 加密 MP4）会先释放旧实例；失败时只能按这个落点重建。
        val resumeAt=currentPosition()
        val switchTicket=com.hgtv.star.shared.player.session.KernelSwitchCoordinator.Ticket(
            sessionId=playbackSession.toLong(),
            generation=generation.toLong(),
            episodeIndex=episodeIndex,
            targetKernelId=option.id,
        )
        com.hgtv.star.shared.player.session.KernelSwitchCoordinator.switchTo(
            this,
            old,
            option.id,
            playbackDecoderMode,
            bufferProfile = PlayerKernels.bufferProfile(resolveTvBufferProfile().name),
            ticket=switchTicket,
            isCurrent={ current ->
                playbackSession.toLong()==current.sessionId &&
                    generation.toLong()==current.generation &&
                    episodeIndex==current.episodeIndex &&
                    selected.id==current.targetKernelId
            },
            onCommitted = { next ->
                val mediaId=next.currentMediaItem?.mediaId.orEmpty()
                detachStablePlayerListener()
                playerView?.player=null
                playerBuildEpoch++
                generation++
                player=next
                configuredPlayer=null
                builtPlayerKernel=selected
                // 这次切换不经过 playEpisode，必须同步「已应用」标记，
                // 否则下一拍 tick 会把它当成「设置没生效」再重建一次。
                appliedUserKernelId=selected.id
                builtPlayerDecoderMode=playbackDecoderMode
                builtPlayerBufferProfile=resolveTvBufferProfile()
                // 新实例接管前把上一代状态清掉；candidate 的 READY 回调会重新置位。
                playbackSessionState.release()
                playerView?.player=next
                configurePlayer(next)
                ensureStablePlayerListener(next)
                playbackBinding=PlaybackBinding(
                    player=next,
                    generation=generation,
                    session=playbackSession,
                    mediaId=mediaId,
                    recommendEntry=screen=="recommend",
                    playbackStarted=android.os.SystemClock.elapsedRealtime(),
                    prefetched=true,
                    reuse=true,
                )
                showHint("已切换内核：${selected.label}")
            },
            onFailed = { problem,oldReleased ->
                library.playerKernel=previous
                appliedUserKernelId=previous.id
                if(oldReleased) {
                    // 旧实例已经释放，不重建的话播放页会停在一台死播放器上。
                    playEpisode(episodeIndex,resumeAt,requestedAutoplay,recovering=true)
                }
                showHint("切换失败：${problem.message ?: "请重试"}")
            },
        )
    }
}

/**
 * 内核管理：目录里没有的条目可以安装，已安装的可以更新 / 卸载。
 *
 * 有更新的条目在右侧画红点；点开后才是“更新内核 / 卸载内核”的动作，播放选择器
 * 不会出现任何更新提示。内置 exo / system 只有在动态插件版本更高时才显示更新，
 * 卸载后自动回到随包代码。
 */
fun TvMainActivity.showKernelManager(anchor: TextView? = null) {
    if (!uiKernel.hasCatalog(this)) {
        showHint("正在获取在线内核…")
        uiKernel.refreshCatalog(this) { result ->
            if (isDestroyed) return@refreshCatalog
            result.onFailure { problem ->
                showHint("获取内核目录失败：${problem.message ?: "请稍后重试"}")
            }
            showKernelManagerNow(anchor)
        }
        return
    }
    showKernelManagerNow(anchor)
}

private fun TvMainActivity.showKernelManagerNow(anchor: TextView?) {
    val options = uiKernel.manageOptions(this)
    if (options.isEmpty()) {
        showHint("没有可用的播放内核")
        return
    }
    val labels = options.map { option ->
        val version = when {
            option.updateAvailable -> "${option.installedVersionName} → ${option.latestVersionName}"
            option.installed -> option.installedVersionName
            else -> option.latestVersionName
        }.takeIf { it.isNotBlank() }
        buildString {
            append(option.label)
            append("  ·  ")
            append(option.managementState)
            if (version != null) {
                append("  ")
                append(version)
            }
        }
    }
    val badges = options.indices.filter { options[it].updateAvailable }.toSet()
    val dialog = TvDialog(this, "内核管理")
    dialog.message("内核只在更新后替换；播放选择器只显示本机已安装且可用的内核。")
    dialog.choices(labels, -1, badges = badges) { index ->
        showKernelActions(options[index], anchor)
    }
    dialog.button("关闭")
    dialog.show()
}

private fun TvMainActivity.showKernelActions(option: KernelOption, anchor: TextView?) {
    val dialog = TvDialog(this, option.label)
    dialog.message(
        buildString {
            append("当前版本：")
            append(option.installedVersionName.ifBlank { "未安装" })
            if (option.updateAvailable) {
                append("\n可更新到：")
                append(option.latestVersionName)
            }
            if (option.hasBuiltIn) {
                append("\n随包内置版本始终保留，卸载动态插件后会回到内置版本。")
            }
            if (option.pluginFailed) {
                append("\n该插件加载失败，已暂时回退到内置版本；可以更新或卸载。")
            }
        },
    )
    if (option.updateAvailable) {
        dialog.button("更新内核", tone = ButtonTone.PRIMARY) {
            installKernelFromManager(option, anchor)
        }
    } else if (option.canInstall) {
        dialog.button("安装内核", tone = ButtonTone.PRIMARY) {
            installKernelFromManager(option, anchor)
        }
    }
    if (option.canUninstall) {
        dialog.button("卸载内核", tone = ButtonTone.DANGER) {
            uninstallKernelFromManager(option, anchor)
        }
    }
    dialog.button("关闭")
    dialog.show()
}

private fun TvMainActivity.installKernelFromManager(option: KernelOption, anchor: TextView?) {
    showHint("正在下载 ${option.label}…")
    uiKernel.installFromUrl(this, option) { result ->
        if (isDestroyed) return@installFromUrl
        result.onSuccess { installed ->
            showHint("已安装 ${installed.label} ${installed.installedVersionName}")
            anchor?.let { if (it is TvSettingButton) it.setBadge(uiKernel.hasUpdates(this)) }
        }.onFailure { problem ->
            showHint("内核安装失败：${problem.message ?: "请稍后重试"}")
        }
    }
}

private fun TvMainActivity.uninstallKernelFromManager(option: KernelOption, anchor: TextView?) {
    uiKernel.uninstall(this, option.id) { result ->
        if (isDestroyed) return@uninstall
        result.onSuccess {
            if (!option.hasBuiltIn && library.playerKernel.id == option.id) {
                library.playerKernel = PlayerKernel.EXO
                kernelFallbackUsed = false
                forceExoForSession = false
            }
            showHint("已卸载 ${option.label}")
            anchor?.let { if (it is TvSettingButton) it.setBadge(uiKernel.hasUpdates(this)) }
        }.onFailure { problem ->
            showHint("卸载失败：${problem.message ?: "请稍后重试"}")
        }
    }
}

/**
 * 每行卡片数：4 / 5 / 6 / 7 / 8（全局）。
 *
 * 列数变少时卡片变宽，封面与卡片文字一起按比例放大（见 `HomeScreen.textScale` /
 * `SeriesGrid.gridTextScale`）。首页剧架与所有卡片栅格共用这一份设置。
 * 改完只落盘，回到列表时按新列数重建；正在看的页面不受影响。
 */
