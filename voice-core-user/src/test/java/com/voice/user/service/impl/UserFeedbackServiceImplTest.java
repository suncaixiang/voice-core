package com.voice.user.service.impl;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.infrastructure.media.model.MediaUpload;
import com.voice.infrastructure.media.model.StoredObject;
import com.voice.user.dao.MediaResourceMapper;
import com.voice.user.dao.UserFeedbackMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserFeedbackDO;
import com.voice.user.model.AdminFeedbackQuery;
import com.voice.user.model.command.SubmitFeedbackCommand;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 反馈内容、资源登记、附件存在性和后台分页回归。
 *
 * @author scx
 */
class UserFeedbackServiceImplTest {
    /** 当前登录用户。 */
    private static final String USER = "01234567";
    /** 主表写入。 */
    private final UserFeedbackMapper feedback = mock(UserFeedbackMapper.class);
    /** 附件批量查询。 */
    private final MediaResourceMapper resources = mock(MediaResourceMapper.class);
    /** 只替换外部存储，保留文件登记流程。 */
    private final MediaStorageService storage = mock(MediaStorageService.class);
    /** 使用真实资源服务校验附件查询和资源登记。 */
    private final MediaResourceServiceImpl media = new MediaResourceServiceImpl();
    /** 被测反馈服务。 */
    private final UserFeedbackServiceImpl service = new UserFeedbackServiceImpl();

    /** 不引入内容审核和用户完善资料依赖。 */
    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "feedback", feedback);
        ReflectionTestUtils.setField(media, "resources", resources);
        ReflectionTestUtils.setField(media, "storage", storage);
        ReflectionTestUtils.setField(service, "resources", media);
        ReflectionTestUtils.setField(service, "json", new ObjectMapper());
    }

    /** 通过真实 Mapper 验证反馈提交时的客户端信息和历史空字段都能被后台读取。 */
    @Test
    void readsClientEnvironmentFromFeedbackRow() {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            // H2 用文本列模拟 MySQL 存储的附件数组，反馈的设备信息允许全部留空。
            new JdbcTemplate(pool).execute("""
                    CREATE TABLE user_feedback(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8),
                      issue_type VARCHAR(32) NOT NULL, description TEXT NOT NULL, whatsapp TEXT, attachments TEXT,
                      app_version VARCHAR(32), platform VARCHAR(16), device_model VARCHAR(128), os_version VARCHAR(32),
                      client_language VARCHAR(32), created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                      modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)
                    """);
            var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.setMapUnderscoreToCamelCase(true);
            var interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.H2));
            config.addInterceptor(interceptor);
            config.addMapper(UserFeedbackMapper.class);
            var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
            ReflectionTestUtils.setField(service, "feedback", session.getMapper(UserFeedbackMapper.class));

            service.submit(command());
            var current = command();
            current.setUserId(null);
            current.setIssueType("LOGIN_REGISTRATION");
            current.setAppVersion("1.2.3");
            current.setPlatform("IOS");
            current.setDeviceModel("iPhone 15 Pro");
            current.setOsVersion("18.2.1");
            current.setLanguage("zh-CN");
            service.submit(current);

            var rows = service.page(new AdminFeedbackQuery()).items();
            assertEquals(2, rows.size());
            var latest = rows.getFirst();
            assertNull(latest.getUserId());
            assertEquals("1.2.3", latest.getAppVersion());
            assertEquals("IOS", latest.getPlatform());
            assertEquals("iPhone 15 Pro", latest.getDeviceModel());
            assertEquals("18.2.1", latest.getOsVersion());
            assertEquals("zh-CN", latest.getLanguage());
            var previous = rows.getLast();
            assertEquals(USER, previous.getUserId());
            assertNull(previous.getAppVersion());
            assertNull(previous.getPlatform());
            assertNull(previous.getDeviceModel());
            assertNull(previous.getOsVersion());
            assertNull(previous.getLanguage());
        }
    }

    /** 只要求选择类型和说明，保留数字前导零及可见字符边界。 */
    @Test
    void acceptsTextOnlyAndPreservesLeadingZero() {
        var command = command();
        command.setDescription("😀".repeat(200));
        command.setWhatsapp("00012");
        service.submit(command);
        var saved = ArgumentCaptor.forClass(UserFeedbackDO.class);
        verify(feedback).insert(saved.capture());
        assertEquals("00012", saved.getValue().getWhatsapp());
        assertEquals(USER, saved.getValue().getUserId());
        assertEquals("CHAT", saved.getValue().getIssueType());
        assertEquals(command.getDescription(), saved.getValue().getDescription());
        assertNull(FeedbackRules.feedback(command()).getWhatsapp());
        assertEquals("[]", saved.getValue().getAttachmentKeys());
        verifyNoInteractions(resources);
    }

    /** 非数字联系方式、空描述、未知类型、超长或重复附件均不能落库。 */
    @Test
    void rejectsInvalidFieldsBeforeInsert() {
        var command = command();
        command.setWhatsapp("+12");
        assertThrows(BizException.class, () -> service.submit(command));
        command.setWhatsapp("");
        command.setDescription("  ");
        assertThrows(BizException.class, () -> service.submit(command));
        command.setDescription("x".repeat(201));
        assertThrows(BizException.class, () -> service.submit(command));
        command.setDescription("test");
        command.setIssueType("OTHER");
        assertThrows(BizException.class, () -> service.submit(command));
        command.setIssueType("SECURITY");
        var keys = List.of(key("a"), key("b"), key("c"), key("d"));
        for (var bad : List.of(keys, List.of(key("a"), key("a")), List.of(key("b").replace("feedback/", "avatar/")),
                List.of("a".repeat(32)), List.of("https://example.invalid/" + key("a")))) {
            command.setObjectKeys(bad);
            assertThrows(BizException.class, () -> service.submit(command));
        }
        verifyNoInteractions(feedback, resources);
    }

    /** 部分附件不存在时不能保存反馈。 */
    @Test
    void rejectsMissingFiles() {
        var command = command();
        var keys = List.of(key("a"), key("b"), key("c"));
        command.setObjectKeys(keys);
        when(resources.listByKeys("FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(2, new MediaResourceDO()));
        assertThrows(BizException.class, () -> service.submit(command));
        verifyNoInteractions(feedback);
    }

    /** 当前场景下没有该资源时，不能把对象键写入反馈表。 */
    @Test
    void rejectsUnknownKey() {
        var command = command();
        var keys = List.of(key("a"));
        command.setObjectKeys(keys);
        when(resources.listByKeys("FEEDBACK", keys)).thenReturn(List.of());
        assertThrows(BizException.class, () -> service.submit(command));
        verify(resources).listByKeys("FEEDBACK", keys);
        verifyNoInteractions(feedback);
    }

    /** 每次上传只登记一个资源，第四个文件仍可登记。数量限制只属于反馈提交。 */
    @Test
    void recordsIndividualResourcesWithoutBatchLimit() {
        for (String id : List.of("a", "b", "c", "d")) {
            var file = new StoredObject();
            file.setObjectKey(key(id));
            file.setContentType("image/png");
            var upload = new MediaUpload(ImageScene.FEEDBACK, new byte[128]);
            when(storage.uploadImage(upload)).thenReturn(file);
            media.upload(upload);
        }
        var saved = ArgumentCaptor.forClass(MediaResourceDO.class);
        verify(resources, times(4)).insert(saved.capture());
        for (var row : saved.getAllValues()) {
            assertEquals("FEEDBACK", row.getScene());
            assertEquals("PASSED", row.getStatus());
            assertEquals("image/png", row.getContentType());
            assertEquals(128, row.getByteSize());
        }
        assertEquals(key("d"), saved.getValue().getObjectKey());
    }

    /** 只保存按提交顺序排列的三个对象键。 */
    @Test
    void savesOrderedKeysInsteadOfDuplicatingMetadata() {
        var keys = List.of(key("c"), key("a").replace(".png", ".mov"), key("b"));
        when(resources.listByKeys("FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(3, new MediaResourceDO()));
        var command = command();
        command.setObjectKeys(keys);
        service.submit(command);
        var saved = ArgumentCaptor.forClass(UserFeedbackDO.class);
        verify(feedback).insert(saved.capture());
        assertEquals("[\"" + String.join("\",\"", keys) + "\"]", saved.getValue().getAttachmentKeys());
    }

    /** 匿名登录反馈无账号，联系方式保留前导零，不触碰资源表。 */
    @Test
    void acceptsAnonymousLoginFeedback() {
        var command = command();
        command.setUserId(null);
        command.setIssueType("LOGIN_REGISTRATION");
        command.setWhatsapp("00123");
        service.submit(command);
        var saved = ArgumentCaptor.forClass(UserFeedbackDO.class);
        verify(feedback).insert(saved.capture());
        assertNull(saved.getValue().getUserId());
        assertEquals("LOGIN_REGISTRATION", saved.getValue().getIssueType());
        assertEquals("00123", saved.getValue().getWhatsapp());
        assertEquals("[]", saved.getValue().getAttachmentKeys());
        verifyNoInteractions(resources);
    }

    /** 匿名反馈按登录问题场景查询附件。 */
    @Test
    void acceptsAnonymousLoginFeedbackAttachments() {
        var keys = List.of(loginKey("a"), loginKey("b").replace(".png", ".mov"));
        var upload = new MediaUpload(ImageScene.LOGIN_FEEDBACK, new byte[20]);
        var file = new StoredObject();
        file.setObjectKey(keys.getFirst());
        when(storage.uploadImage(upload)).thenReturn(file);
        media.upload(upload);
        var resource = ArgumentCaptor.forClass(MediaResourceDO.class);
        verify(resources).insert(resource.capture());
        assertEquals("LOGIN_FEEDBACK", resource.getValue().getScene());
        assertEquals("PASSED", resource.getValue().getStatus());
        when(resources.listByKeys("LOGIN_FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(2, new MediaResourceDO()));

        var command = command();
        command.setUserId(null);
        command.setIssueType("LOGIN_REGISTRATION");
        command.setObjectKeys(keys);
        service.submit(command);
        var saved = ArgumentCaptor.forClass(UserFeedbackDO.class);
        verify(feedback).insert(saved.capture());
        assertNull(saved.getValue().getUserId());
        assertEquals("[\"" + String.join("\",\"", keys) + "\"]", saved.getValue().getAttachmentKeys());
    }

    /** 匿名反馈也必须校验全部附件存在。 */
    @Test
    void rejectsUnmatchedAnonymousAttachments() {
        var command = command();
        command.setUserId(null);
        command.setIssueType("LOGIN_REGISTRATION");
        var keys = List.of(loginKey("b"), loginKey("a"));
        command.setObjectKeys(keys);
        when(resources.listByKeys("LOGIN_FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(1, new MediaResourceDO()));
        assertThrows(BizException.class, () -> service.submit(command));
        verify(resources).listByKeys("LOGIN_FEEDBACK", keys);
        verifyNoInteractions(feedback);
    }

    /** 跳过 App 直接调用 Core 也不能提交当前身份不允许的类型。 */
    @Test
    void rejectsWrongIdentity() {
        var command = command();
        command.setUserId(null);
        assertEquals(ErrorCode.TOKEN_MISSING, assertThrows(BizException.class, () -> service.submit(command)).errorCode());
        verifyNoInteractions(feedback, resources);
    }

    /** 已登录时仍按登录问题场景校验附件，并保留真实提交人。 */
    @Test
    void acceptsLoginFeedbackForAuthenticatedUser() {
        var command = command();
        command.setIssueType("LOGIN_REGISTRATION");
        var keys = List.of(loginKey("a"));
        command.setObjectKeys(keys);
        when(resources.listByKeys("LOGIN_FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(1, new MediaResourceDO()));
        service.submit(command);
        var saved = ArgumentCaptor.forClass(UserFeedbackDO.class);
        verify(feedback).insert(saved.capture());
        assertEquals(USER, saved.getValue().getUserId());
        assertEquals("LOGIN_REGISTRATION", saved.getValue().getIssueType());
        verify(resources).listByKeys("LOGIN_FEEDBACK", keys);
    }

    /** 不同提交人可重复使用同一附件，提交只读资源表。 */
    @Test
    void allowsReusingAttachmentsAcrossSubmissions() {
        var command = command();
        command.setUserId(null);
        command.setIssueType("LOGIN_REGISTRATION");
        var keys = List.of(loginKey("a"));
        command.setObjectKeys(keys);
        when(resources.listByKeys("LOGIN_FEEDBACK", keys)).thenReturn(java.util.Collections.nCopies(1, new MediaResourceDO()));
        service.submit(command);
        command.setUserId(USER);
        service.submit(command);
        verify(feedback, times(2)).insert(any(UserFeedbackDO.class));
        verify(resources, times(2)).listByKeys("LOGIN_FEEDBACK", keys);
        org.mockito.Mockito.verifyNoMoreInteractions(resources);
    }

    /** 登录问题和其他问题的附件目录不可互换，即使其他参数均合法。 */
    @Test
    void rejectsCrossSceneKeysBeforeLookup() {
        var command = command();
        command.setObjectKeys(List.of(loginKey("a")));
        assertThrows(BizException.class, () -> service.submit(command));
        command.setIssueType("LOGIN_REGISTRATION");
        command.setObjectKeys(List.of(key("a")));
        assertThrows(BizException.class, () -> service.submit(command));
        command.setUserId(null);
        command.setObjectKeys(List.of(loginKey("b"), key("c")));
        assertThrows(BizException.class, () -> service.submit(command));
        verifyNoInteractions(feedback, resources);
    }

    /** 有附件时直接使用反馈表里的顺序，同页纯文字反馈仍返回空列表。 */
    @Test
    void pageReadsOrderedKeysWithoutQueryingResources() {
        var row = new UserFeedbackDO();
        row.setId(7L);
        row.setUserId(USER);
        String video = key("b").replace(".png", ".mov");
        String image = key("a");
        row.setAttachmentKeys("[\"" + video + "\",\"" + image + "\"]");
        var text = new UserFeedbackDO();
        text.setId(5L);
        text.setAttachmentKeys("[]");
        var page = new Page<UserFeedbackDO>(1, 20, 2);
        page.setRecords(List.of(row, text));
        when(feedback.page(any(), isNull())).thenReturn(page);

        var result = service.page(new AdminFeedbackQuery());
        assertEquals(2, result.total());
        assertEquals(USER, result.items().getFirst().getUserId());
        assertEquals(List.of(video, image), result.items().getFirst().getObjectKeys());
        assertEquals(List.of(), result.items().getLast().getObjectKeys());
        verifyNoInteractions(resources, storage);
    }

    /** 问题类型是唯一筛选条件，纯文字反馈不查询资源表。 */
    @Test
    void filtersByIssueTypeAndKeepsTextOnlyFeedback() {
        var query = new AdminFeedbackQuery();
        query.setIssueType("CHAT");
        var row = new UserFeedbackDO();
        row.setId(1L);
        row.setUserId(USER);
        row.setIssueType("CHAT");
        var page = new Page<UserFeedbackDO>(1, 20, 1);
        page.setRecords(List.of(row));
        when(feedback.page(any(), eq("CHAT"))).thenReturn(page);
        var result = service.page(query).items().getFirst();
        assertEquals("CHAT", result.getIssueType());
        assertEquals(List.of(), result.getObjectKeys());
        verifyNoInteractions(resources);
    }

    /** 未知类型不能被当成查询全部反馈。 */
    @Test
    void rejectsUnknownIssueTypeBeforeQuery() {
        var query = new AdminFeedbackQuery();
        query.setIssueType("INVALID");
        assertThrows(BizException.class, () -> service.page(query));
        verifyNoInteractions(feedback, resources);
    }

    /** 生成与上传响应一致的测试对象键。 */
    private static String key(String id) {
        return "feedback/20261217/" + id.repeat(32) + ".png";
    }

    /** 未登录上传使用独立的登录问题目录。 */
    private static String loginKey(String id) {
        return key(id).replace("feedback/", "feedback/login/");
    }

    /** 构造最简有效的反馈。 */
    private static SubmitFeedbackCommand command() {
        var command = new SubmitFeedbackCommand();
        command.setUserId(USER);
        command.setIssueType("CHAT");
        command.setDescription("聊天发送失败");
        return command;
    }
}
