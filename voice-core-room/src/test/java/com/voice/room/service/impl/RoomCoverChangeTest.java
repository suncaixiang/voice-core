package com.voice.room.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.voice.common.error.BizException;
import com.voice.config.service.SensitiveWordService;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.model.RoomSetting;
import com.voice.room.model.RoomView;
import com.voice.room.model.command.RoomInfoCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomSettingService;
import com.voice.room.util.RoomViews;
import com.voice.user.dao.MediaChangeRequestMapper;
import com.voice.user.dao.MediaResourceMapper;
import com.voice.user.dao.MediaReviewRecordMapper;
import com.voice.user.enums.ImageReviewStatus;
import com.voice.user.model.MediaReviewDecision;
import com.voice.user.service.impl.MediaResourceServiceImpl;
import com.voice.user.service.impl.MediaReviewCoordinator;
import com.voice.user.service.impl.MediaReviewServiceImpl;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

/**
 * 通过真实 Mapper 和独立事务验证房间封面的替换、预览隔离和审核回写。
 *
 * @author scx
 */
class RoomCoverChangeTest {
    /** 同一位管理员管理两间房。 */
    private static final String FIRST = "10000001";
    /** 第二位管理员可更换第一间房的封面。 */
    private static final String SECOND = "10000002";
    /** 独立数据库，允许多个线程同时提交换图。 */
    private final HikariDataSource pool = new HikariDataSource();
    /** 校验申请及审核单绑定。 */
    private JdbcTemplate sql;
    /** 模拟审核事务。 */
    private TransactionTemplate tx;
    /** 读取房间最新键。 */
    private RoomInfoMapper rooms;
    /** 提交换图。 */
    private final RoomInfoServiceImpl info = new RoomInfoServiceImpl();
    /** 处理审核结论。 */
    private final RoomCoverReviewServiceImpl review = new RoomCoverReviewServiceImpl();
    /** 读取资源及当前可公开的封面。 */
    private final MediaResourceServiceImpl resources = new MediaResourceServiceImpl();
    /** 缺图和拒绝使用同一默认图。 */
    private final RoomSettingService settings = mock(RoomSettingService.class);
    /** 核对公开展示变动通知的目标房间。 */
    private final RoomEventPublisher publisher = mock(RoomEventPublisher.class);

    /** 复用实际的更新、审核、展示逻辑，仅隔离会话、外部审核任务、审计和广播。 */
    @BeforeEach
    void prepare() {
        pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
        sql = new JdbcTemplate(pool);
        tables();
        var manager = new DataSourceTransactionManager(pool);
        tx = new TransactionTemplate(manager);
        var config = new MybatisConfiguration(new Environment("test", new SpringManagedTransactionFactory(), pool));
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(RoomInfoMapper.class);
        config.addMapper(MediaResourceMapper.class);
        config.addMapper(MediaChangeRequestMapper.class);
        config.addMapper(MediaReviewRecordMapper.class);
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        rooms = session.getMapper(RoomInfoMapper.class);
        var changes = session.getMapper(MediaChangeRequestMapper.class);
        setField(resources, "resources", session.getMapper(MediaResourceMapper.class));
        var reviews = new MediaReviewServiceImpl();
        setField(reviews, "reviews", session.getMapper(MediaReviewRecordMapper.class));
        setField(reviews, "resources", resources);
        setField(reviews, "coordinator", mock(MediaReviewCoordinator.class));
        var access = mock(RoomAccessPolicy.class);
        when(access.lockManagedRoom(any())).thenAnswer(call -> rooms.lock(call.<RoomSessionCommand>getArgument(0).roomNo()));
        var words = mock(SensitiveWordService.class);
        when(words.masker()).thenReturn(UnaryOperator.identity());
        setField(info, "access", access);
        setField(info, "sensitiveWords", words);
        setField(info, "userTransactionManager", manager);
        setField(info, "covers", new RoomCoverWriter(changes, resources, reviews));
        setField(review, "changes", changes);
        for (Object target : List.of(info, review)) {
            setField(target, "rooms", rooms);
            setField(target, "resources", resources);
            setField(target, "history", mock(RoomOperationLogService.class));
            setField(target, "publisher", publisher);
        }
        var defaults = new RoomSetting();
        defaults.setDefaultRoomCoverKey("default");
        when(settings.cached()).thenReturn(defaults);
    }

    /** 只建立本次会读取的列，两间房均有公开封面。 */
    private void tables() {
        sql.execute("CREATE TABLE room_info(room_no CHAR(7) PRIMARY KEY, status VARCHAR, room_name VARCHAR,"
                + " cover_key VARCHAR, introduction VARCHAR, announcement VARCHAR, modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        sql.execute("CREATE TABLE media_resource(id BIGINT PRIMARY KEY, scene VARCHAR, object_key VARCHAR UNIQUE, status VARCHAR)");
        sql.execute("CREATE TABLE media_change_request(id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id CHAR(8), scene VARCHAR,"
                + " resource_id BIGINT, review_id BIGINT UNIQUE, object_key VARCHAR, previous_key VARCHAR, status VARCHAR)");
        sql.execute("CREATE TABLE media_review_record(id BIGINT AUTO_INCREMENT PRIMARY KEY, resource_id BIGINT, scene VARCHAR,"
                + " object_key VARCHAR, machine_status VARCHAR, human_status VARCHAR, created TIMESTAMP)");
        sql.update("INSERT INTO room_info(room_no,status,room_name,cover_key) VALUES "
                + "('0123456','ACTIVE','Night',?),('0123457','ACTIVE','Night',?)", key(1), key(5));
        for (int id = 1; id <= 5; id++) {
            sql.update("INSERT INTO media_resource VALUES (?,'ROOM_COVER',?,?)", id, key(id),
                    id == 1 || id == 5 ? "PASSED" : "UPLOADED");
        }
    }

    /** 清理独立库。 */
    @AfterEach
    void close() {
        pool.close();
    }

    /** 甲管理两间房，乙只替换第一间房。旧审核单不能影响最新封面和第二间房。 */
    @Test
    void replacementIsScopedToCurrentRoomAndOnlyLatestSubmitterPreviews() {
        submit("0123456", FIRST, 2);
        submit("0123457", FIRST, 4);
        submit("0123456", SECOND, 3);
        assertEquals("CANCELLED", status(2));
        assertEquals("REVIEWING", status(4));
        assertEquals(key(1), views(FIRST).getFirst().getCoverKey());
        assertNull(views(FIRST).getFirst().getDetailCoverKey());
        assertNull(views(FIRST).getFirst().getCoverReviewStatus());
        assertEquals(key(4), views(FIRST).getLast().getCoverKey());
        assertEquals(key(3), views(SECOND).getFirst().getCoverKey());
        assertEquals(ImageReviewStatus.PENDING, views(SECOND).getFirst().getCoverReviewStatus());
        assertEquals(key(5), views(SECOND).getLast().getCoverKey());

        decide(2, true, null);
        assertThrows(BizException.class, () -> decide(2, true, 9L));
        assertEquals(key(1), views(null).getFirst().getCoverKey());
        verifyNoInteractions(publisher);
        decide(3, true, null);
        verify(publisher).changed("0123456", RoomInfoField.COVER_URL);
        assertEquals(key(3), views(null).getFirst().getCoverKey());
        assertEquals(key(4), views(FIRST).getLast().getCoverKey());
    }

    /** 已公开图被人工撤回时要刷新房间，新图审核结论仍可独立生效。 */
    @Test
    void withdrawingPreviousCoverInvalidatesPublicFallback() {
        submit("0123456", FIRST, 2);
        decide(2, true, null);
        submit("0123456", SECOND, 3);
        assertEquals(key(2), views(null).getFirst().getCoverKey());
        decide(2, false, 9L);
        verify(publisher, org.mockito.Mockito.times(2)).changed("0123456", RoomInfoField.COVER_URL);
        assertEquals("default", views(null).getFirst().getCoverKey());
        assertEquals(key(3), views(SECOND).getFirst().getCoverKey());
        decide(3, false, null);
        assertEquals("default", views(SECOND).getFirst().getCoverKey());
        assertEquals(ImageReviewStatus.REJECTED, views(SECOND).getFirst().getCoverReviewStatus());
        decide(3, true, 9L);
        assertEquals(key(3), views(null).getFirst().getCoverKey());
        assertEquals("PASSED", status(3));
    }

    /** 两人同时换图，后拿到房间锁的请求接替预览资格，不能把另一张待审图作为公开图。 */
    @Test
    void concurrentSubmissionsLeaveOnePendingCover() throws Exception {
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                submit("0123456", FIRST, 2);
                return null;
            });
            var two = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                submit("0123456", SECOND, 3);
                return null;
            });
            one.get(10, TimeUnit.SECONDS);
            two.get(10, TimeUnit.SECONDS);
        }
        boolean firstWon = key(2).equals(rooms.lock("0123456").getCoverKey());
        assertEquals("REVIEWING", status(firstWon ? 2 : 3));
        assertEquals("CANCELLED", status(firstWon ? 3 : 2));
        assertEquals(key(firstWon ? 2 : 3), views(firstWon ? FIRST : SECOND).getFirst().getCoverKey());
        assertEquals(key(1), views(firstWon ? SECOND : FIRST).getFirst().getCoverKey());
    }

    /** 两个操作人使用不同登录上下文。 */
    private void submit(String room, String user, int image) {
        var command = new RoomInfoCommand();
        command.setRoomName("Night");
        command.setCoverKey(key(image));
        info.update(new RoomSessionCommand(room, user, "login", "sid", "REGULAR", "NORMAL"), command);
    }

    /** 用提交时实际生成的审核单编号回写。 */
    private void decide(int image, boolean passed, Long reviewer) {
        long id = sql.queryForObject("SELECT id FROM media_review_record WHERE resource_id=?", Long.class, image);
        tx.executeWithoutResult(ignored -> review.complete(new MediaReviewDecision(id, image, passed, key(image), reviewer)));
    }

    /** 按资源核对申请状态，不能按操作人取最近一条。 */
    private String status(int image) {
        return sql.queryForObject("SELECT status FROM media_change_request WHERE resource_id=?", String.class, image);
    }

    /** 同一批查询两间房，模拟列表按查看人选择公开图和本人预览。 */
    private List<RoomView> views(String viewer) {
        return RoomViews.forApp(resources, settings, List.of(rooms.lock("0123456"), rooms.lock("0123457")), viewer);
    }

    /** 构造符合房间封面上传规则的对象键。 */
    private static String key(int image) {
        return "room-cover/20261220/" + String.valueOf(image).repeat(32) + ".png";
    }
}
