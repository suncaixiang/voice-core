package com.voice.room.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voice.common.text.AppClock;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.media.MediaStorageService;
import com.voice.infrastructure.redis.RedisScripts;
import com.voice.infrastructure.redis.RoomRedisKeys;
import com.voice.room.dao.RoomEventTaskMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomEventTaskDO;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomEventType;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomMemberOp;
import com.voice.room.enums.RoomRole;
import com.voice.room.enums.RoomStatus;
import com.voice.room.service.RoomSettingService;
import com.voice.room.util.RoomViews;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.UserPresenceService;
import jakarta.annotation.Resource;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 按原租约领取资料和角色通知，校验发布条件并确认本次投递。
 *
 * @author scx
 */
@Component
class RoomEventDelivery {
    /** 投递日志仅含任务编号和异常类型。 */
    private static final Logger LOG = LoggerFactory.getLogger(RoomEventDelivery.class);

    /** 业务事务中的独立投递任务。 */
    @Resource
    private RoomEventTaskMapper tasks;

    /** 角色广播前按需加载管理员集合。 */
    @Resource
    private RoomMemberSnapshot snapshot;

    /** 资料事件与其他房间消息共用 WS 顺序。 */
    private static final String INFO = RedisScripts.load("room/info-changed.lua");

    /** 当前房间资料。 */
    @Resource
    private RoomInfoMapper rooms;

    /** 公开封面审核状态。 */
    @Resource
    private MediaResourceService resources;

    /** 审核未通过时使用默认图。 */
    @Resource
    private RoomSettingService settings;

    /** 对象键转换展示地址。 */
    @Resource
    private MediaStorageService storage;

    /** 房间频道。 */
    @Resource
    private UserPresenceService presence;

    /** 房间内投递互斥。 */
    @Resource
    private RedissonClient redis;

    /** 只序列化公开的字段。 */
    @Resource
    private ObjectMapper json;

    /** 即时与定时任务共用领取。库中截止时间精确到秒，同时作为本轮领取标识。 */
    void publish(long id) {
        try {
            LocalDateTime now = AppClock.now().withNano(0);
            LocalDateTime until = now.plusSeconds(15);
            if (tasks.claim(id, now, until) == 1) {
                RoomEventTaskDO task = tasks.owned(id, until);
                if (task != null) {
                    publishOwned(task, until);
                }
            }
        } catch (RuntimeException ex) {
            LOG.warn("房间通知待补偿 id={} type={}", id, ex.getClass().getSimpleName());
        }
    }

    /** 房间锁保护重读和发布顺序，持锁期间不保留领取事务。 */
    private void publishOwned(RoomEventTaskDO task, LocalDateTime until) {
        String room = task.getRoomNo();
        var lock = redis.getLock(RoomRedisKeys.BASE + room + ":publish");
        if (!lock.tryLock()) {
            return;
        }
        try {
            if (AppClock.now().isBefore(until) && dispatch(task, until)) {
                tasks.completeOwned(task.getId(), until);
            }
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    /** 只处理明确支持的类型。解散后不再补发旧房资料或角色。 */
    private boolean dispatch(RoomEventTaskDO task, LocalDateTime until) {
        var row = rooms.getByRoomNo(task.getRoomNo());
        boolean inactive = row == null || !RoomStatus.ACTIVE.matches(row.getStatus());
        return switch (RoomEventType.fromName(task.getEventType())) {
            case ROOM_INFO_CHANGED -> inactive || send(row, task, until);
            case ROOM_ADMIN_ADDED -> inactive || notifyRole(task, RoomRole.ADMIN, until);
            case ROOM_ADMIN_REMOVED -> inactive || notifyRole(task, RoomRole.MEMBER, until);
            case null, default -> {
                LOG.warn("未识别房间任务 id={}", task.getId());
                yield false;
            }
        };
    }

    /** 回填可能等待房间行锁，发送前再次检查租约。反向变更由脚本识别。 */
    private boolean notifyRole(RoomEventTaskDO task, RoomRole role, LocalDateTime until) {
        snapshot.loadAdmins(task.getRoomNo());
        if (!AppClock.now().isBefore(until)) {
            return false;
        }
        publishRole(task.getRoomNo(), task.getUserId(), role);
        return true;
    }

    /** 脚本按当前角色原子判断并广播，角色反转后拒绝旧通知。 */
    void publishRole(String roomNo, String userId, RoomRole role) {
        RoomScripts.run(redis, RoomMemberOp.ADMIN, RoomRedisKeys.channel(presence.pushChannel()),
                roomNo, userId, role.name(), RoomEventType.forRole(role).name());
    }

    /** 只重读允许公开的字段。 */
    private boolean send(RoomInfoDO row, RoomEventTaskDO task, LocalDateTime until) {
        ObjectNode data = json.createObjectNode();
        var names = data.putArray("changedFields");
        for (String name : task.getChangedFields().split(",")) {
            // 先按公开字段白名单解析，未知字段不能部分投递或删除待办。
            RoomInfoField field = RoomInfoField.fromField(name);
            names.add(field.getField());
            data.set(field.getField(), json.valueToTree(value(row, field)));
        }
        String channel = RoomRedisKeys.channel(presence.pushChannel());
        return AppClock.now().isBefore(until) && RedisScripts.number(redis, INFO, List.of(RoomRedisKeys.BASE), channel,
                row.getRoomNo(), JsonUtils.write(json, data), RoomEventType.ROOM_INFO_CHANGED.name()) >= 0;
    }

    /** 显式限定可公开的字段。原图键、密码、操作人等不进入广播。 */
    private Object value(RoomInfoDO row, RoomInfoField field) {
        return switch (field) {
            case ROOM_NAME -> row.getRoomName();
            case INTRODUCTION -> row.getIntroduction();
            case ANNOUNCEMENT -> row.getAnnouncement();
            case COVER_URL -> coverUrl(row);
            case BACKGROUND_URL -> storage.publicUrl(row.getBackgroundKey());
            case BACKGROUND_KEY -> row.getBackgroundKey();
            default -> setting(row, field);
        };
    }

    /** 设置类字段取当前生效值，未配置取值规则的字段不能直接发给客户端。 */
    private static Object setting(RoomInfoDO row, RoomInfoField field) {
        return switch (field) {
            case COUNTRY_CODE -> row.getCountryCode();
            case SEAT_COUNT -> row.getSeatCount();
            case SEAT_MODE -> row.getSeatMode();
            case QUEUE_MODE -> row.getQueueMode();
            case ACCESS_TYPE -> row.getAccessType();
            default -> throw new IllegalArgumentException("未配置房间通知字段取值");
        };
    }

    /** 与 App 详情共用审核结果和默认图规则，避免暴露未通过的原图。 */
    private String coverUrl(RoomInfoDO row) {
        var view = RoomViews.forApp(resources, settings, List.of(row)).getFirst();
        return storage.publicUrl(view.getCoverKey());
    }
}
