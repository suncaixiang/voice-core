package com.voice.infrastructure.contentsecurity;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.aliyun.credentials.models.CredentialModel;
import com.aliyun.green20220302.models.ImageModerationResponse;
import com.aliyun.green20220302.models.ImageModerationResponseBody;
import com.aliyun.green20220302.models.ImageModerationResponseBody.ImageModerationResponseBodyData;
import com.aliyun.green20220302.models.ImageModerationResponseBody.ImageModerationResponseBodyDataResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;
import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图片审核判定。不访问阿里云，也不读取 ECS 角色。
 *
 * @author scx
 */
class AliyunContentSecurityServiceTest {
    private static final String URL = "https://bucket.s3.eu-central-1.amazonaws.com/a.png?X-Amz-Signature=secret-signature";
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void normalImagePasses() throws Exception {
        ImageModerationResult result = service(response(200, "none", "nonLabel")).moderateImage(URL, "avatar-1");
        assertTrue(result.passed());
        assertEquals(ModerationStatus.PASS, result.getStatus());
        assertEquals("none", result.getRiskLevel());
        assertEquals("req-1", result.getRequestId());
        assertTrue(result.getLabels().isEmpty());
    }

    @Test
    void lowRiskPasses() throws Exception {
        ImageModerationResult result = service(response(200, "low", "nonLabel")).moderateImage(URL, "avatar-1");
        assertTrue(result.passed());
    }

    @Test
    void riskyImageIsRejected() throws Exception {
        ImageModerationResult result = service(response(200, "high", "porn")).moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
        assertEquals(ModerationStatus.REJECT, result.getStatus());
        assertEquals(List.of("porn"), result.getLabels());
    }

    @Test
    void mediumRiskIsNotPublished() throws Exception {
        ImageModerationResult result = service(response(200, "medium", "violent")).moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
        assertEquals(ModerationStatus.REJECT, result.getStatus());
    }

    @Test
    void unknownRiskIsNotPublished() throws Exception {
        ImageModerationResult result = service(response(200, "", "nonLabel")).moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
    }

    @Test
    void invalidImageCodeIsRejected() throws Exception {
        ImageModerationResult result = service(response(404, null, null)).moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
        assertEquals(ModerationStatus.REJECT, result.getStatus());
        assertEquals("图片地址无效", result.getMessage());
    }

    @Test
    void serviceErrorIsNotPublished() throws Exception {
        ImageModerationResult result = service(response(500, null, null)).moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
        assertEquals(ModerationStatus.UNAVAILABLE, result.getStatus());
    }

    @Test
    void clientUrlAndMetadataHostAreRejectedWithoutCalling() {
        AtomicInteger calls = new AtomicInteger();
        AliyunContentSecurityService service = service(request -> {
            calls.incrementAndGet();
            return response(200, "none", "nonLabel");
        });
        assertFalse(service.moderateImage("http://cdn.example.com/a.png", "avatar-1").passed());
        assertFalse(service.moderateImage("https://169.254.169.254/latest/meta-data", "avatar-1").passed());
        assertFalse(service.moderateImage("https://user:token@cdn.example.com/a.png", "avatar-1").passed());
        assertEquals(0, calls.get());
    }

    @Test
    void missingClientDoesNotPass() {
        AliyunContentSecurityService service = new AliyunContentSecurityService(json, null, "postImageCheckByVL_global");
        ImageModerationResult result = service.moderateImage(URL, "avatar-1");
        assertFalse(result.passed());
        assertEquals(ModerationStatus.UNAVAILABLE, result.getStatus());
        assertEquals("内容安全配置不可用", result.getMessage());
    }

    @Test
    void readTimeoutIsNotRetried() {
        AtomicInteger calls = new AtomicInteger();
        AliyunContentSecurityService service = service(request -> {
            calls.incrementAndGet();
            throw new SocketTimeoutException("Read timed out");
        });
        ImageModerationResult result = service.moderateImage(URL, "avatar-1");
        assertEquals(1, calls.get());
        assertFalse(result.passed());
        assertEquals(ModerationStatus.UNAVAILABLE, result.getStatus());
    }

    @Test
    void connectFailureRetriesOnceThenStops() {
        AtomicInteger calls = new AtomicInteger();
        AliyunContentSecurityService service = service(request -> {
            calls.incrementAndGet();
            throw new ConnectException("Connection refused");
        });
        ImageModerationResult result = service.moderateImage(URL, "avatar-1");
        assertEquals(2, calls.get());
        assertFalse(result.passed());
    }

    @Test
    void permissionFailureIsNotRetriedOrPassed() {
        AtomicInteger calls = new AtomicInteger();
        AliyunContentSecurityService service = service(request -> {
            calls.incrementAndGet();
            throw new IllegalStateException("Forbidden.NoPermission");
        });
        ImageModerationResult result = service.moderateImage(URL, "avatar-1");
        assertEquals(1, calls.get());
        assertEquals("内容安全权限不足", result.getMessage());
        assertFalse(result.passed());
    }

    /**
     * tea-openapi 0.3.8 用字段读取 providerName。凭证库换成没有这个字段的版本时，机器审核会在发请求时崩溃。
     */
    @Test
    void credentialModelKeepsProviderName() {
        CredentialModel model = CredentialModel.builder().providerName("ecs_ram_role").build();
        assertEquals("ecs_ram_role", model.providerName);
    }

    @Test
    void logsDoNotContainSignedQuery() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(AliyunContentSecurityService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            service(request -> {
                throw new SocketTimeoutException("Read timed out");
            }).moderateImage(URL, "avatar-1");
            String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).reduce("", (left, right) -> left + "\n" + right);
            assertFalse(logs.contains("X-Amz-Signature"));
            assertFalse(logs.contains("secret-signature"));
            assertTrue(logs.contains("bucket.s3.eu-central-1.amazonaws.com"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    private AliyunContentSecurityService service(ImageModerationResponse response) {
        return service(request -> response);
    }

    private AliyunContentSecurityService service(ImageModerator moderator) {
        return new AliyunContentSecurityService(json, moderator, "postImageCheckByVL_global");
    }

    private static ImageModerationResponse response(int code, String riskLevel, String label) {
        ImageModerationResponseBodyDataResult item = new ImageModerationResponseBodyDataResult();
        item.setLabel(label);
        ImageModerationResponseBodyData data = new ImageModerationResponseBodyData();
        data.setRiskLevel(riskLevel);
        data.setResult(List.of(item));
        ImageModerationResponseBody body = new ImageModerationResponseBody();
        body.setCode(code);
        body.setRequestId("req-1");
        body.setData(data);
        ImageModerationResponse response = new ImageModerationResponse();
        response.setBody(body);
        return response;
    }
}
