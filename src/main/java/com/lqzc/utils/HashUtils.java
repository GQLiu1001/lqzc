package com.lqzc.utils;

import com.lqzc.common.exception.LianqingException;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 流式 SHA-256 内容摘要与瓷砖素材文件魔数签名校验工具。
 */
public final class HashUtils {

    private static final int STREAM_BUFFER_SIZE = 64 * 1024;

    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "gif", "tif", "tiff", "mp4", "pdf"
    );

    private static final Map<String, String> MIME_TYPES = Map.of(
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "png", "image/png",
            "webp", "image/webp",
            "gif", "image/gif",
            "tif", "image/tiff",
            "tiff", "image/tiff",
            "mp4", "video/mp4",
            "pdf", "application/pdf"
    );

    private HashUtils() {
    }

    public static String sha256(InputStream inputStream) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    public static boolean isValidSha256(String hash) {
        return StringUtils.hasText(hash) && hash.matches("^[0-9a-fA-F]{64}$");
    }

    public static String extractAndValidateExtension(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            throw new LianqingException("文件名不能为空");
        }
        String normalized = fileName.replace('\\', '/');
        int slashIdx = normalized.lastIndexOf('/');
        if (slashIdx >= 0) {
            normalized = normalized.substring(slashIdx + 1);
        }
        int dotIdx = normalized.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == normalized.length() - 1) {
            throw new LianqingException("文件缺少合法扩展名");
        }
        String ext = normalized.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
        if (!SUPPORTED_EXTENSIONS.contains(ext)) {
            throw new LianqingException("不支持的素材格式: ." + ext);
        }
        return ext;
    }

    public static String normalizeFileName(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            throw new LianqingException("文件名不能为空");
        }
        String normalized = fileName.replace('\\', '/');
        int slashIdx = normalized.lastIndexOf('/');
        String baseName = slashIdx >= 0 ? normalized.substring(slashIdx + 1) : normalized;
        if (!StringUtils.hasText(baseName)) {
            throw new LianqingException("文件名不能为空");
        }
        return baseName;
    }

    public static String resolveMimeType(String extension) {
        return MIME_TYPES.getOrDefault(extension.toLowerCase(Locale.ROOT), "application/octet-stream");
    }

    /**
     * 校验文件头部魔数（Magic Bytes）是否与声明扩展名匹配，防止伪造后缀污染去重存储池。
     */
    public static void validateMagicHeader(byte[] header, String extension) {
        if (header == null || header.length < 4) {
            throw new LianqingException("文件内容为空或损坏");
        }
        String ext = extension.toLowerCase(Locale.ROOT);
        boolean matched = switch (ext) {
            case "jpg", "jpeg" -> (header[0] & 0xFF) == 0xFF
                    && (header[1] & 0xFF) == 0xD8
                    && (header[2] & 0xFF) == 0xFF;
            case "png" -> header.length >= 8
                    && (header[0] & 0xFF) == 0x89
                    && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                    && (header[4] & 0xFF) == 0x0D && (header[5] & 0xFF) == 0x0A
                    && (header[6] & 0xFF) == 0x1A && (header[7] & 0xFF) == 0x0A;
            case "gif" -> header.length >= 6
                    && header[0] == 'G' && header[1] == 'I' && header[2] == 'F' && header[3] == '8';
            case "webp" -> header.length >= 12
                    && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                    && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P';
            case "tif", "tiff" -> ((header[0] == 'I' && header[1] == 'I' && (header[2] & 0xFF) == 0x2A && header[3] == 0x00)
                    || (header[0] == 'M' && header[1] == 'M' && header[2] == 0x00 && (header[3] & 0xFF) == 0x2A));
            case "pdf" -> header[0] == '%' && header[1] == 'P' && header[2] == 'D' && header[3] == 'F';
            case "mp4" -> header.length >= 8
                    && header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p';
            default -> false;
        };
        if (!matched) {
            throw new LianqingException("文件内容头签名与扩展名 ." + ext + " 不匹配");
        }
    }
}
