// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.io.IOException;

/**
 * 宿主提供给内核的随机读取流。
 *
 * <p>加密片源由宿主解密，内核只按位置读明文；Exo 内核把它包成 DataSource，
 * System/IJK/MPV 可以忽略它并使用本地 HTTP 代理 URL。</p>
 */
public interface KernelStreamProvider {
    long length();

    int read(long position, byte[] buffer, int offset, int length) throws IOException;

    default void close() {
    }
}
