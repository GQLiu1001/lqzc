package com.lqzc.center;

import com.amazonaws.HttpMethod;
import com.amazonaws.auth.AWSCredentials;
import com.amazonaws.auth.AWSStaticCredentialsProvider;
import com.amazonaws.auth.BasicAWSCredentials;
import com.amazonaws.client.builder.AwsClientBuilder;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.AmazonS3ClientBuilder;
import com.amazonaws.services.s3.model.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Cloudflare R2 / S3 兼容对象存储中心，支持内容寻址（CAS）存储与大文件分片断点续传（S3 Multipart Upload）。
 */
@Slf4j
@Service
public class R2StorageCenter {

    private final AmazonS3 s3client;
    private final String bucketName;
    private final String publicUrl;

    @Autowired
    public R2StorageCenter(@Value("${cloudflare.r2.endpoint}") String endpoint,
                           @Value("${cloudflare.r2.access-key-id}") String accessKeyId,
                           @Value("${cloudflare.r2.secret-access-key}") String secretAccessKey,
                           @Value("${cloudflare.r2.bucket-name}") String bucketName,
                           @Value("${cloudflare.r2.public-url}") String publicUrl) {
        log.info("初始化R2存储中心，端点: {}, 存储桶: {}", endpoint, bucketName);
        AWSCredentials credentials = new BasicAWSCredentials(accessKeyId, secretAccessKey);
        AwsClientBuilder.EndpointConfiguration endpointConfiguration =
                new AwsClientBuilder.EndpointConfiguration(endpoint, "auto");
        this.s3client = AmazonS3ClientBuilder.standard()
                .withCredentials(new AWSStaticCredentialsProvider(credentials))
                .withEndpointConfiguration(endpointConfiguration)
                .withPathStyleAccessEnabled(true)
                .build();
        this.bucketName = bucketName;
        this.publicUrl = trimTrailingSlash(publicUrl);
    }

    public R2StorageCenter(AmazonS3 s3client, String bucketName, String publicUrl) {
        this.s3client = s3client;
        this.bucketName = bucketName;
        this.publicUrl = trimTrailingSlash(publicUrl);
    }

    /**
     * 兼容旧版单文件随机名上传接口。
     */
    public String uploadFile(MultipartFile file) {
        try (InputStream inputStream = file.getInputStream()) {
            String originalFilename = file.getOriginalFilename();
            String fileExtension = "";
            if (originalFilename != null && originalFilename.contains(".")) {
                fileExtension = originalFilename.substring(originalFilename.lastIndexOf("."));
            }
            String uniqueFileName = UUID.randomUUID() + fileExtension;
            return uploadObject(uniqueFileName, inputStream, file.getSize(), file.getContentType());
        } catch (Exception e) {
            log.error("上传文件到R2失败", e);
            throw new RuntimeException("文件上传到R2失败", e);
        }
    }

    public boolean objectExists(String objectKey) {
        return s3client.doesObjectExist(bucketName, objectKey);
    }

    public String uploadObject(String objectKey, InputStream inputStream, long size, String contentType) {
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(size);
        if (contentType != null) {
            metadata.setContentType(contentType);
        }
        s3client.putObject(bucketName, objectKey, inputStream, metadata);
        return buildPublicUrl(objectKey);
    }

    public String initiateMultipartUpload(String objectKey, String contentType) {
        ObjectMetadata metadata = new ObjectMetadata();
        if (contentType != null) {
            metadata.setContentType(contentType);
        }
        InitiateMultipartUploadRequest request = new InitiateMultipartUploadRequest(bucketName, objectKey, metadata);
        InitiateMultipartUploadResult result = s3client.initiateMultipartUpload(request);
        return result.getUploadId();
    }

    public String generatePresignedPartUploadUrl(String objectKey, String s3UploadId, int partNumber, long expiryMillis) {
        Date expiration = new Date(System.currentTimeMillis() + expiryMillis);
        GeneratePresignedUrlRequest request = new GeneratePresignedUrlRequest(bucketName, objectKey, HttpMethod.PUT)
                .withExpiration(expiration);
        request.addRequestParameter("uploadId", s3UploadId);
        request.addRequestParameter("partNumber", String.valueOf(partNumber));
        URL url = s3client.generatePresignedUrl(request);
        return url.toString();
    }

    public PartETag uploadPart(String objectKey, String s3UploadId, int partNumber, InputStream inputStream, long partSize) {
        UploadPartRequest request = new UploadPartRequest()
                .withBucketName(bucketName)
                .withKey(objectKey)
                .withUploadId(s3UploadId)
                .withPartNumber(partNumber)
                .withInputStream(inputStream)
                .withPartSize(partSize);
        return s3client.uploadPart(request).getPartETag();
    }

    public List<PartSummary> listUploadedParts(String objectKey, String s3UploadId) {
        List<PartSummary> allParts = new ArrayList<>();
        Integer marker = null;
        PartListing listing;
        do {
            ListPartsRequest req = new ListPartsRequest(bucketName, objectKey, s3UploadId);
            if (marker != null) {
                req.setPartNumberMarker(marker);
            }
            listing = s3client.listParts(req);
            if (listing.getParts() != null) {
                allParts.addAll(listing.getParts());
            }
            marker = listing.getNextPartNumberMarker();
        } while (listing.isTruncated());
        allParts.sort(Comparator.comparingInt(PartSummary::getPartNumber));
        return allParts;
    }

    public void completeMultipartUpload(String objectKey, String s3UploadId, List<PartSummary> parts) {
        List<PartETag> partETags = parts.stream()
                .map(p -> new PartETag(p.getPartNumber(), p.getETag()))
                .toList();
        CompleteMultipartUploadRequest request =
                new CompleteMultipartUploadRequest(bucketName, objectKey, s3UploadId, partETags);
        s3client.completeMultipartUpload(request);
    }

    public void abortMultipartUpload(String objectKey, String s3UploadId) {
        s3client.abortMultipartUpload(new AbortMultipartUploadRequest(bucketName, objectKey, s3UploadId));
    }

    public long getObjectSize(String objectKey) {
        return s3client.getObjectMetadata(bucketName, objectKey).getContentLength();
    }

    public InputStream openObjectStream(String objectKey) {
        return s3client.getObject(bucketName, objectKey).getObjectContent();
    }

    public void copyObject(String sourceKey, String targetKey) {
        s3client.copyObject(bucketName, sourceKey, bucketName, targetKey);
    }

    public void deleteObject(String objectKey) {
        s3client.deleteObject(bucketName, objectKey);
    }

    public String buildPublicUrl(String objectKey) {
        if (objectKey.startsWith("/")) {
            return publicUrl + objectKey;
        }
        return publicUrl + "/" + objectKey;
    }

    private static String trimTrailingSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
