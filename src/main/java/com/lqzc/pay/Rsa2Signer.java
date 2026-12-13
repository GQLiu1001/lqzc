package com.lqzc.pay;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 标准 RSA2（SHA256withRSA）加签与验签工具，1:1 对齐支付宝开放平台回调签名规范：
 * 1. 过滤空值与 sign / sign_type 字段；
 * 2. 按参数名 ASCII 升序拼接为 key1=value1&key2=value2；
 * 3. 使用 2048 位 RSA 私钥生成 SHA256withRSA 签名并用 Base64 编码，验签侧用对应公钥校验。
 */
@Component
public class Rsa2Signer {

    private static final String SIGN_ALGORITHM = "SHA256withRSA";

    private final PrivateKey privateKey;
    private final PublicKey publicKey;

    public Rsa2Signer() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            this.privateKey = pair.getPrivate();
            this.publicKey = pair.getPublic();
        } catch (Exception e) {
            throw new IllegalStateException("初始化 RSA2 密钥对失败", e);
        }
    }

    public String buildSignContent(Map<String, String> params) {
        TreeMap<String, String> sorted = new TreeMap<>();
        params.forEach((k, v) -> {
            if (k != null && !k.isBlank()
                    && !"sign".equals(k)
                    && !"sign_type".equals(k)
                    && v != null && !v.isBlank()) {
                sorted.put(k, v);
            }
        });
        return sorted.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
    }

    public String sign(Map<String, String> params) {
        try {
            String content = buildSignContent(params);
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initSign(privateKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("RSA2 加签失败", e);
        }
    }

    public boolean verify(Map<String, String> params) {
        if (params == null) {
            return false;
        }
        String sign = params.get("sign");
        if (sign == null || sign.isBlank()) {
            return false;
        }
        try {
            String content = buildSignContent(params);
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initVerify(publicKey);
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(sign));
        } catch (Exception e) {
            return false;
        }
    }
}
