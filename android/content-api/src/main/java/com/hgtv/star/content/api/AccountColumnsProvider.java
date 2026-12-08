// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Set;

/**
 * 可选能力：按栏目拉取账号数据。
 *
 * 账号页经常只需要刷新一栏（例如只刷「预约」）。实现本接口的平台可以按
 * {@code columns} 只取对应栏目，省流量省 RTT；宿主会把未请求的栏目用上一份
 * 数据补回，不会因为部分刷新丢掉其它栏。没实现的平台回落到
 * {@link AccountProvider#snapshot(AccountRequest)} 的全量快照。
 *
 * {@code columns} 取值与 {@link AccountSnapshot} 的栏目键一致
 * （「资料」/「收藏」/「历史」/「点赞」/「预约」）；空集合表示全量。
 */
public interface AccountColumnsProvider {
    AccountSnapshot snapshot(AccountRequest request, Set<String> columns) throws ContentException;
}
