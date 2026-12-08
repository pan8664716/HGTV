// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * dx150-edge-v1 加密通道：ECDH P-256 → HKDF-SHA256 → AES-256-GCM。
 *
 * 握手：客户端生成 P-256 临时密钥对，将未压缩 65 字节公钥（0x04||X||Y）做无填充 Base64URL 编码，
 * POST /api/{scope}/request {"v":1,"type":"hello","client_pub":...}；
 * 服务端返回 kid/sid/site/server_pub/salt/expires_at；
 * 共享密钥经 HKDF-SHA256(salt) 展开为 req/res 两个方向的 32 字节密钥。
 *
 * 调用：AES-GCM 加密 {"request": envelope} 包体；nonce 前 8 字节全 0，
 * 后 4 字节为大端会话序号；AAD 为 "{info}\n{req|res}\n{seq}\n{ts}"；同一会话序号严格递增。
 */
final class HgEdgeCrypto {
    private static final String PROTOCOL = "dx150-edge-v1";
    private static final int MAX_SEQUENCE = 16384;
    private static final char[] B64_STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final char[] B64_URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    /** 加密会话：一个 (scope, origin) 对应一条加密通道。 */
    static final class Session {
        final String scope;
        final String kid;
        final String sid;
        final String info;
        final byte[] keyReq;
        final byte[] keyRes;
        final long expiresAtMs;
        final long clockOffsetSec;
        int sequence;

        Session(String scope, JSONObject hello, byte[] sharedSecret) throws Exception {
            this.scope = scope;
            this.kid = hello.getString("kid");
            this.sid = hello.getString("sid");
            String site = hello.getString("site");
            long serverTime = hello.getLong("server_time");
            long expiresAt = hello.getLong("expires_at");
            byte[] salt = decodeBase64Url(hello.getString("salt"));
            if (salt.length != 32) throw new IllegalArgumentException("salt 长度无效: " + salt.length);
            long ttl = expiresAt - serverTime;
            if (ttl <= 0 || ttl > 600) throw new IllegalArgumentException("握手有效期异常: " + ttl);

            this.info = PROTOCOL + "\n" + scope + "\n" + site + "\n" + kid + "\n" + sid;
            this.keyReq = derive(sharedSecret, salt, this.info + "\nreq");
            this.keyRes = derive(sharedSecret, salt, this.info + "\nres");
            this.expiresAtMs = System.currentTimeMillis() + ttl * 1000L;
            this.clockOffsetSec = serverTime - System.currentTimeMillis() / 1000L;
            this.sequence = 0;
        }

        boolean isStale() {
            return expiresAtMs <= System.currentTimeMillis() + 5000L || sequence >= MAX_SEQUENCE;
        }
    }

    /** 生成 ECDH P-256 临时密钥对。 */
    static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /** 导出 WebCrypto raw 格式未压缩 P-256 公钥（65 字节：0x04 || X(32) || Y(32)）。 */
    static byte[] exportRawPublicKey(PublicKey publicKey) {
        if (!(publicKey instanceof ECPublicKey)) {
            throw new IllegalArgumentException("仅支持 EC 公钥");
        }
        ECPoint point = ((ECPublicKey) publicKey).getW();
        byte[] raw = new byte[65];
        raw[0] = 0x04;
        copyCoordinate(point.getAffineX(), raw, 1, 32);
        copyCoordinate(point.getAffineY(), raw, 33, 32);
        return raw;
    }

    private static void copyCoordinate(BigInteger value, byte[] dest, int offset, int length) {
        byte[] bytes = value.toByteArray();
        int srcPos = 0;
        int srcLen = bytes.length;
        if (srcLen > length && bytes[0] == 0) {
            srcPos = 1;
            srcLen--;
        }
        if (srcLen > length) {
            throw new IllegalArgumentException("EC 坐标长度超出 P-256: " + srcLen);
        }
        System.arraycopy(bytes, srcPos, dest, offset + (length - srcLen), srcLen);
    }

    /** 由未压缩 65 字节服务端公钥计算 ECDH 共享密钥。 */
    static byte[] sharedSecret(PrivateKey privateKey, byte[] serverPubBytes) throws Exception {
        if (serverPubBytes == null || serverPubBytes.length != 65 || serverPubBytes[0] != 0x04) {
            throw new IllegalArgumentException("服务端公钥格式无效");
        }
        ECParameterSpec ecSpec = privateKey instanceof ECKey ? ((ECKey) privateKey).getParams() : null;
        if (ecSpec == null) {
            AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
            params.init(new ECGenParameterSpec("secp256r1"));
            ecSpec = params.getParameterSpec(ECParameterSpec.class);
        }
        byte[] x = Arrays.copyOfRange(serverPubBytes, 1, 33);
        byte[] y = Arrays.copyOfRange(serverPubBytes, 33, 65);
        ECPoint point = new ECPoint(new BigInteger(1, x), new BigInteger(1, y));
        PublicKey serverPub = KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, ecSpec));
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(privateKey);
        agreement.doPhase(serverPub, true);
        return agreement.generateSecret();
    }

    /** RFC 5869 HKDF-SHA256(salt, ikm, info, L=32) → 32 字节密钥。 */
    static byte[] derive(byte[] ikm, byte[] salt, String info) throws Exception {
        Mac hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = hmac.doFinal(ikm);
        Mac expand = Mac.getInstance("HmacSHA256");
        expand.init(new SecretKeySpec(prk, "HmacSHA256"));
        expand.update(info.getBytes(StandardCharsets.UTF_8));
        expand.update((byte) 0x01);
        return Arrays.copyOf(expand.doFinal(), 32);
    }

    /** AES-256-GCM 加密（密文含 16 字节认证 tag）。 */
    static byte[] encrypt(byte[] key, byte[] nonce, byte[] aad, byte[] plain) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        if (aad != null && aad.length > 0) cipher.updateAAD(aad);
        return cipher.doFinal(plain);
    }

    /** AES-256-GCM 解密。 */
    static byte[] decrypt(byte[] key, byte[] nonce, byte[] aad, byte[] sealed) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        if (aad != null && aad.length > 0) cipher.updateAAD(aad);
        return cipher.doFinal(sealed);
    }

    /** 构造 12 字节 nonce：前 8 字节全 0，后 4 字节大端序号。 */
    static byte[] buildNonce(int sequence) {
        byte[] nonce = new byte[12];
        nonce[8]  = (byte) (sequence >>> 24);
        nonce[9]  = (byte) (sequence >>> 16);
        nonce[10] = (byte) (sequence >>> 8);
        nonce[11] = (byte) sequence;
        return nonce;
    }

    /** 构造加密请求包体 JSON。 */
    static String encryptRequest(Session session, JSONObject envelope, String token, int sequence) throws Exception {
        long ts = System.currentTimeMillis() / 1000L + session.clockOffsetSec;
        String aad = session.info + "\nreq\n" + sequence + "\n" + ts;
        JSONObject packet = new JSONObject();
        packet.put("request", envelope);
        if (token != null && !token.isEmpty()) packet.put("authorization", "Bearer " + token);
        byte[] nonce = buildNonce(sequence);
        byte[] sealed = encrypt(session.keyReq, nonce, aad.getBytes(StandardCharsets.UTF_8),
                packet.toString().getBytes(StandardCharsets.UTF_8));
        JSONObject payload = new JSONObject();
        payload.put("v", 1);
        payload.put("type", "call");
        payload.put("kid", session.kid);
        payload.put("sid", session.sid);
        payload.put("seq", sequence);
        payload.put("ts", ts);
        payload.put("ciphertext", encodeBase64Url(sealed));
        return payload.toString();
    }

    /** 解密响应包体。 */
    static byte[] decryptResponse(Session session, int sequence, long ts, String ciphertext) throws Exception {
        String aad = session.info + "\nres\n" + sequence + "\n" + ts;
        byte[] nonce = buildNonce(sequence);
        byte[] sealed = decodeBase64Url(ciphertext);
        return decrypt(session.keyRes, nonce, aad.getBytes(StandardCharsets.UTF_8), sealed);
    }

    static String encodeBase64(byte[] data) {
        return encode(data, B64_STD, true);
    }

    static String encodeBase64Url(byte[] data) {
        return encode(data, B64_URL, false);
    }

    static byte[] decodeBase64(String text) {
        return decode(text, false);
    }

    static byte[] decodeBase64Url(String text) {
        return decode(text, true);
    }

    private static String encode(byte[] data, char[] alphabet, boolean pad) {
        StringBuilder out = new StringBuilder((data.length + 2) / 3 * 4);
        int index = 0;
        while (index < data.length) {
            int b0 = data[index++] & 0xFF;
            int remaining = data.length - index;
            int b1 = remaining > 0 ? data[index++] & 0xFF : 0;
            int b2 = remaining > 1 ? data[index++] & 0xFF : 0;
            out.append(alphabet[b0 >>> 2]);
            out.append(alphabet[((b0 & 0x03) << 4) | (b1 >>> 4)]);
            if (remaining > 0) {
                out.append(alphabet[((b1 & 0x0F) << 2) | (b2 >>> 6)]);
            } else if (pad) {
                out.append('=');
            }
            if (remaining > 1) {
                out.append(alphabet[b2 & 0x3F]);
            } else if (pad) {
                out.append('=');
            }
        }
        return out.toString();
    }

    private static byte[] decode(String value, boolean urlSafe) {
        if (value == null) throw new IllegalArgumentException("Base64 不能为空");
        String cleaned = value.trim();
        int len = cleaned.length();
        while (len > 0 && cleaned.charAt(len - 1) == '=') len--;
        byte[] out = new byte[(len * 3) / 4];
        int outPos = 0;
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < len; i++) {
            char c = cleaned.charAt(i);
            int d;
            if (c >= 'A' && c <= 'Z') d = c - 'A';
            else if (c >= 'a' && c <= 'z') d = c - 'a' + 26;
            else if (c >= '0' && c <= '9') d = c - '0' + 52;
            else if ((c == '+' && !urlSafe) || (c == '-' && urlSafe)) d = 62;
            else if ((c == '/' && !urlSafe) || (c == '_' && urlSafe)) d = 63;
            else throw new IllegalArgumentException("Base64 字符无效: " + c);
            acc = (acc << 6) | d;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out[outPos++] = (byte) ((acc >>> bits) & 0xFF);
            }
        }
        return outPos == out.length ? out : Arrays.copyOf(out, outPos);
    }

    private HgEdgeCrypto() {}
}
