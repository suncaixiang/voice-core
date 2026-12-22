package com.voice.room.dao;

import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.enums.RoomEventType;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 验证即时与补偿并发领取、过期重领及旧线程迟到完成。
 *
 * @author scx
 */
class RoomEventTaskMapperTest {
    /** 两个独立连接只能有一个取得本轮租约，迟到的删除不得清理新租约。 */
    @Test
    void competingClaimsAndLateCompletion() throws Exception {
        try (var pool = new HikariDataSource();
             var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            pool.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL");
            var sql = new JdbcTemplate(pool);
            sql.execute("""
                    CREATE TABLE room_event_task(id BIGINT AUTO_INCREMENT PRIMARY KEY, room_no CHAR(7),
                      event_type VARCHAR(32), changed_fields VARCHAR(255), user_id CHAR(8),
                      session_digest CHAR(64), former_admin BOOLEAN, retry_at DATETIME)
                    """);
            var config = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), pool));
            config.setMapUnderscoreToCamelCase(true);
            config.addMapper(RoomEventTaskMapper.class);
            var mapper = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config)).getMapper(RoomEventTaskMapper.class);
            var now = LocalDateTime.now().withNano(0);
            var until = now.plusSeconds(15);
            var task = new RoomEventTaskDO();
            task.setRoomNo("0123456");
            task.setEventType("ROOM_ADMIN_ADDED");
            task.setUserId("01234567");
            task.setRetryAt(now);
            mapper.insert(task);
            long id = task.getId();
            // 旧字符串记录与枚举参数可以互查，同一用户的角色任务不得被退房清理误删。
            sql.update("INSERT INTO room_event_task(room_no,user_id,event_type,retry_at) VALUES(?,?,?,?)",
                    task.getRoomNo(), task.getUserId(), "ROOM_BLACKLISTED", now);
            var removals = mapper.listByUserAndType(task.getRoomNo(), task.getUserId(), RoomEventType.ROOM_BLACKLISTED);
            assertEquals(1, removals.size());
            mapper.complete(id, RoomEventType.ROOM_BLACKLISTED);
            mapper.complete(removals.getFirst().getId(), RoomEventType.ROOM_BLACKLISTED);
            assertEquals(1, mapper.due(now).size());
            var ready = new CyclicBarrier(2);
            java.util.concurrent.Callable<Integer> claim = () -> {
                ready.await(5, TimeUnit.SECONDS);
                return mapper.claim(id, now, until);
            };
            var first = workers.submit(claim);
            var second = workers.submit(claim);
            assertEquals(1, first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS));
            assertEquals("01234567", mapper.owned(id, until).getUserId());
            var next = until.plusSeconds(15);
            assertEquals(1, mapper.claim(id, until, next));
            assertNull(mapper.owned(id, until));
            assertEquals(0, mapper.completeOwned(id, until));
            assertEquals(1, mapper.completeOwned(id, next));
            assertEquals(0, mapper.claim(id, next, next.plusSeconds(15)));
        }
    }
}
