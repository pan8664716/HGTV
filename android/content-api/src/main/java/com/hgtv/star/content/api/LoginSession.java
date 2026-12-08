// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 一次登录会话。插件持有协议状态，宿主只轮询 / 提交通用输入。
 *
 * 会话是短生命周期的：成功、失败或取消后宿主必须丢弃它。
 */
public interface LoginSession {
    /** 开始会话（二维码出码 / 手机表单初始化）。 */
    LoginState start() throws ContentException;

    /** 二维码轮询；手机方式可返回当前状态。 */
    LoginState poll() throws ContentException;

    /** 手机方式：发送验证码。 */
    LoginState sendCode(String phone) throws ContentException;

    /** 手机方式：提交手机号与验证码。 */
    LoginState submitCode(String phone, String code) throws ContentException;

    /** 上行短信兜底：用户完成短信后让插件继续验证。 */
    LoginState resumeUpsms() throws ContentException;

    /** 放弃会话；实现必须幂等。 */
    void cancel();
}
