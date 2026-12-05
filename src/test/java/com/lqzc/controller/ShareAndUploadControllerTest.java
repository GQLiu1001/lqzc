package com.lqzc.controller;

import com.lqzc.common.resp.AssetUploadResp;
import com.lqzc.common.resp.ChunkUploadInitResp;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.common.resp.ShareResolveResp;
import com.lqzc.service.AssetUploadService;
import com.lqzc.service.ShareLinkService;
import com.lqzc.utils.HashUtils;
import com.lqzc.utils.ShortCodeGenerator;
import com.lqzc.utils.UserContextHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ShareAndUploadControllerTest {

    private ShareLinkService shareLinkService;
    private AssetUploadService assetUploadService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        shareLinkService = mock(ShareLinkService.class);
        assetUploadService = mock(AssetUploadService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                new MallShareController(shareLinkService),
                new ShortLinkRedirectController(shareLinkService),
                new FileUploadController(assetUploadService)
        ).build();
        UserContextHolder.setCustomerId(101L);
        UserContextHolder.setUserId(1L);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void shortLinkControllerSupportsBothJsonLandingAnd302Redirect() throws Exception {
        ShareResolveResp resolved = ShareResolveResp.builder()
                .shortCode("Ab3xK9pQ")
                .bizType(1)
                .targetId(10L)
                .snapshotTitle("简一瓷砖 Y12001")
                .redirectPath("/mall/items?itemId=10")
                .clickCount(5L)
                .build();
        when(shareLinkService.resolveShareLink("Ab3xK9pQ", null)).thenReturn(resolved);

        mockMvc.perform(get("/s/Ab3xK9pQ"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.short_code").value("Ab3xK9pQ"));

        mockMvc.perform(get("/s/Ab3xK9pQ").param("redirect", "true"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/mall/items?itemId=10"));
    }

    @Test
    void mallShareCreateAndFileUploadEndpointsReturnExpectedPayloads() throws Exception {
        when(shareLinkService.createShareLink(any(), eq(1), eq(101L))).thenReturn(
                ShareCreateResp.builder()
                        .shortCode("Zx9Lm2Qw")
                        .shortUrl("/s/Zx9Lm2Qw")
                        .bizType(2)
                        .targetId(3L)
                        .build()
        );

        mockMvc.perform(post("/mall/share/create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"biz_type\":2,\"target_id\":3,\"expire_hours\":48}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.short_code").value("Zx9Lm2Qw"));

        when(assetUploadService.uploadSingleAsset(any(), eq(10L), eq(1), eq(1L))).thenReturn(
                AssetUploadResp.builder()
                        .assetId(88L)
                        .storageId(12L)
                        .url("https://cdn.lqzc.example.com/assets/cas/aa/bb/hash.png")
                        .fileHash("a".repeat(64))
                        .fastUpload(true)
                        .referenceCount(2)
                        .build()
        );

        MockMultipartFile file = new MockMultipartFile("file", "tile.png", "image/png", new byte[]{1, 2, 3});
        mockMvc.perform(multipart("/upload/image").file(file).param("itemId", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fast_upload").value(true))
                .andExpect(jsonPath("$.reference_count").value(2));

        when(assetUploadService.initMultipartUpload(any(), eq(1L))).thenReturn(
                ChunkUploadInitResp.builder()
                        .fastUpload(false)
                        .uploadId("b".repeat(64))
                        .uploadedChunks(List.of(0, 1))
                        .totalChunks(3)
                        .chunkSize(5242880L)
                        .build()
        );

        mockMvc.perform(post("/upload/multipart/init")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"file_name\":\"slab.png\",\"file_size\":15728640,\"chunk_size\":5242880,\"total_chunks\":3,\"file_hash\":\"" + "c".repeat(64) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.uploaded_chunks[0]").value(0))
                .andExpect(jsonPath("$.data.uploaded_chunks[1]").value(1));
    }

    @Test
    void shortCodeAndHashValidatorsRejectInvalidInputs() {
        String generated = ShortCodeGenerator.generateShortCode();
        assertTrue(ShortCodeGenerator.isValidShortCode(generated));
        assertFalse(ShortCodeGenerator.isValidShortCode("bad/code"));
        assertFalse(ShortCodeGenerator.isValidShortCode("123"));

        String sha = HashUtils.sha256("tile-hd-texture");
        assertTrue(HashUtils.isValidSha256(sha));
        assertFalse(HashUtils.isValidSha256("not-a-sha256"));
    }
}
