// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 内容插件可选能力：封面地址改写（协议热修盲区 C1，见架构审核文档）。
 *
 * <p>平台 CDN 的改写规则（域名族识别、模板参数、免签镜像选主）全部由插件自持；
 * 壳层封面加载在请求前调用本接口，未实现时原样使用平台下发的地址。</p>
 */
public interface ImageUrlRewriteProvider {
    /**
     * @param url 平台下发的原始封面地址（可能为空串）。
     * @return 实际请求地址；返回 {@code url} 原样表示不改写（第三方域名、无模板段等）。
     */
    String rewriteCoverUrl(String url);
}
