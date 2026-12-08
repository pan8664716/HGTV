// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 可选：对插件加密图床返回的图片字节流解密；未命中或明文图片返回原数组或 null。 */
public interface ImageDecryptProvider {
    byte[] decryptImage(String url, byte[] data) throws ContentException;
}
