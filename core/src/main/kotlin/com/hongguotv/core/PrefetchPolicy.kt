// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

object PrefetchPolicy {
    const val WARM_BYTES = 2 * 1024 * 1024

    /**
     * 队列里的下一集由 ExoPlayer 预加载的媒体时长。够覆盖切集后的解码器初始化与起播缓冲，
     * 又小于 nearEnd 的 30 秒窗口，保证预加载在切集前完成。
     */
    const val NEXT_EPISODE_PRELOAD_MS = 12_000L

    /** Wall-clock time to the end matters: long episodes must not outlive the slot TTL. */
    fun nearEnd(position: Long, duration: Long, speed: Float): Boolean {
        if (
            duration <= 0 || position < 0 || position >= duration || !speed.isFinite() || speed <= 0
        )
            return false
        return (duration - position) / speed <= 30_000f
    }

    /** Start sooner on short dramas, but do not compete with a starving current episode. */
    fun canStart(
        position: Long,
        duration: Long,
        speed: Float,
        stableFor: Long,
        bufferedAhead: Long,
    ): Boolean =
        nearEnd(position, duration, speed) &&
            stableFor >= 1500 &&
            bufferedAhead >= minOf(5000L, duration - position)
}
