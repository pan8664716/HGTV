// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 可选能力：账号批量删除。
 *
 * 「清空观看记录」一次可能删几十上百条；逐条调用
 * {@link AccountProvider#deleteHistory(String)} 会把一次动作放大成几十个请求。
 * 实现本接口的平台可以用批量接口一次删完。没实现的平台由宿主逐条删除兜底。
 */
public interface AccountBatchProvider {
    /** 全部删除成功返回 true；任何一条失败都返回 false（已删的条目不回滚）。 */
    boolean deleteHistories(List<String> mediaIds) throws ContentException;

    /**
     * 清空云端全部观看记录，并确保 {@code extraMediaIds} 里的本机记录一并删除。
     *
     * 与 {@link #deleteHistories(List)} 的区别：这里会先拉云端全量 id 再删，
     * 远端有、本机不知道的旧记录也会被清掉。没实现的平台由宿主逐条删除
     * 已知 id 兜底（远端独有的记录要等下次全量同步自然消失）。
     */
    boolean clearHistories(List<String> extraMediaIds) throws ContentException;
}
