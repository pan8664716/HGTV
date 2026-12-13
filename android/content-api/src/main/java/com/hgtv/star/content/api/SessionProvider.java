// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Map;

/**
 * 可选能力：登录态、设备身份与网络预热。
 *
 * 宿主（壳）只持有「设备身份与凭据的**真源**」——本机书库；运行时会话是平台插件里
 * 的缓存。宿主在书库读完 / 注册成功 / 登录成功时通过本接口把状态灌进插件，
 * 并通过它查询「是否登录」、注册设备、触发网络预热。所有值都是
 * {@code Map<String,String>} / 基本类型，插件可以自由定义内部表示。
 *
 * <p>凭据快照的键约定（与宿主 {@code AccountCredentials} 一一对应）：
 * {@code cookie} / {@code token} / {@code tsSign} / {@code deviceId} / {@code installId} /
 * {@code cdid} / {@code openudid} / {@code expiresAt}（秒），其余键进设备档案表。</p>
 *
 * <p>注册结果映射的键约定：{@code device_id} / {@code install_id} / {@code klink_egdi} /
 * {@code device_token}；null 表示注册失败（错误详情见 {@link #lastRegisterError()}）。</p>
 *
 * <p>插件未实现本接口时（旧插件包），宿主的会话功能降级：账号页显示未登录、
 * 跳过设备注册与预热，内容浏览不受影响。</p>
 */
public interface SessionProvider {
    boolean isSignedIn();

    Map<String, String> credentialSnapshot();

    boolean applyCredentials(Map<String, String> snapshot);

    void clearCredentials();

    String sessionToken();

    void setSessionToken(String token);

    AccountProfileInfo accountProfile();

    Map<String, String> deviceIdentity();

    /** 当前生效的设备档案（账号设备优先，未登录回落主设备）。 */
    Map<String, String> effectiveDeviceProfile();

    void setDeviceIdentity(Map<String, String> identity);

    void setRegisterProfile(Map<String, String> profile);

    void setCustomDeviceId(String id);

    void setTvDeviceProfile(Map<String, String> profile);

    /**
     * 平台对手动录入的 device_id 做协议校验与归一（如红果：6~32 位十进制、非全零）。
     *
     * <p>返回归一后的 id；null 表示平台判定该 id 非法。宿主设置页用它做前端校验，
     * 协议规则由平台自持（宿主不再内置任何平台的 id 格式）。</p>
     */
    default String normalizeManualDeviceId(String raw) {
        return raw == null ? null : raw.trim();
    }

    /**
     * 由平台生成一份电视端设备档案。
     *
     * 宿主不再自己拼平台私有的 UA / 设备字段；声明了 {@code SESSION} 能力的平台
     * 通过这个方法提供自己的电视档案模板（种子 {@code seed} 保证同一台设备稳定）。
     * 未实现时返回 null，宿主回落到传入的档案。
     */
    default Map<String, String> createTvDeviceProfile(String seed) { return null; }

    /**
     * 由平台生成 HTTP User-Agent。
     *
     * {@code video} 为 true 时用视频路径的 UA，false 用业务接口路径的 UA。
     * 未实现时返回空串，宿主回落到系统默认。
     */
    default String userAgent(Map<String, String> device, boolean video) { return ""; }

    Map<String, String> registerDevice(Map<String, String> profile, boolean withIdentity);

    String lastRegisterError();

    void clearDeviceIdentity();

    Map<String, String> deviceCookieSnapshot();

    Map<String, String> primaryCookieSnapshot();

    boolean restoreDeviceCookies(Map<String, String> cookies);

    int deviceLevel();

    void preconnect();

    void warmSignature();

    boolean refreshTnc(boolean force);

    /**
     * TNC 选主：按组名（如会话心跳的入口组）返回当前 TNC 下发 / 本地记录的首选主机；
     * 没有配置时返回空串，宿主回落到调用方给的默认值。
     */
    String preferredHost(String group);

    void refreshRecommendStatConfig();

    /**
     * 起一个「手机扫码 → 在手机上完成手机号登录」的一次性局域网页面。
     *
     * 电视端出二维码，手机打开后填手机号 / 收验证码 / 按平台要求发上行短信，
     * 全部在页面上完成；登录成功经 [WebLoginCallback.onCredentials] 回到电视，
     * 超时（默认 10 分钟）经 [WebLoginCallback.onExpired] 回调。页面用完即关。
     * 平台不支持这种登录方式时返回 null。
     */
    WebLoginHandle startWebLoginServer(String address, WebLoginCallback callback);
}
