package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.MomentCommentStatus;
import com.voice.user.enums.MomentStatus;
import com.voice.user.enums.ReportMessageType;
import com.voice.user.enums.ReportSource;
import com.voice.user.model.MomentImageView;
import com.voice.user.model.ReportSnapshot;
import com.voice.user.model.command.SubmitReportCommand;
import com.voice.user.service.RoomReportSnapshotProvider;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import java.util.Objects;

/**
 * 按举报入口取得原始内容，确定被举报人，隔离客户端与服务端取证。
 *
 * @author scx
 */
@Service
public class ReportSnapshotService {
    /** 公开用户信息。 */
    @Resource
    private UserAccountMapper accounts;
    /** 快照固定为举报时的公开资料，包括当时生效的默认图。 */
    @Resource
    private com.voice.user.service.ProfileImageDisplayService profileImages;
    /** 已发布动态。 */
    @Resource
    private UserMomentMapper moments;
    /** 评论与回复。 */
    @Resource
    private UserMomentCommentMapper comments;
    /** 按原始顺序读取动态图片。 */
    @Resource
    private UserMomentImageMapper images;
    /** 复用客户端的图片展示规则。 */
    @Resource
    private MomentRowSupport rows;
    /** 房间模块核实房间可用性。 */
    @Resource
    private RoomReportSnapshotProvider rooms;

    /** 只信任各入口实际需要的参数，针对最终确认的内容作者检查本人限制。 */
    public ReportSnapshot capture(SubmitReportCommand command) {
        String target = command.getTargetId();
        ReportSnapshot snapshot = switch (command.getSource().getTargetType()) {
            case USER -> user(command);
            case MOMENT -> moment(target);
            case MOMENT_COMMENT -> comment(target);
            case ROOM -> rooms.snapshot(ReportRules.roomNo(target));
            case PRIVATE_MESSAGE, ROOM_MESSAGE -> message(command);
        };
        // 只有房间本身使用房主身份，房间资料卡和公屏仍然比较对应用户。
        String author = Objects.requireNonNullElse(snapshot.getUserId(), snapshot.getOwnerUserId());
        if (author.equals(command.getReporterUserId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能举报自己或自己的内容");
        }
        return snapshot;
    }

    /** 仅接受业务用户号，不将未公开的账号属性复制到举报中。 */
    private UserAccountDO account(String userId) {
        if (userId == null || !userId.matches("[0-9]{8}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "被举报用户号不正确");
        }
        UserAccountDO user = accounts.getByUserId(userId);
        if (user == null || AccountStatus.CANCELLED.matches(user.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    /** 三种用户举报复用同一份公开资料，仅房间资料卡保留房号。 */
    private ReportSnapshot user(SubmitReportCommand command) {
        UserAccountDO user = account(command.getTargetId());
        var snapshot = new ReportSnapshot();
        snapshot.setOrigin(ReportSnapshot.Origin.SERVER);
        snapshot.setUserId(user.getUserId());
        snapshot.setNickname(user.getNickname());
        var visible = profileImages.profile(null, user.getUserId(), user.getGender(), user.getAvatarKey(), user.getBackgroundKey());
        snapshot.setAvatarKey(visible.avatar().displayKey());
        snapshot.setBackgroundKey(visible.background().displayKey());
        snapshot.setGender(user.getGender());
        snapshot.setIntroduction(user.getIntroduction());
        if (command.getSource() == ReportSource.ROOM_USER_CARD) {
            snapshot.setRoomNo(relatedRoom(command.getRoomNo()));
        }
        return snapshot;
    }

    /** 资料卡和公屏举报均只记录房间号，不读取成员、角色或口令。 */
    private String relatedRoom(String roomNo) {
        rooms.requireActive(ReportRules.roomNo(roomNo));
        return roomNo;
    }

    /** 只对公开动态及其下的评论取证，排除隐藏或已删除的动态。 */
    private UserMomentDO published(long id) {
        var row = moments.selectById(id);
        if (row == null || !MomentStatus.COMPLETED.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        return row;
    }

    /** 动态快照还原展示图片，拒绝使用前端传入的作者或未通过审核的原图。 */
    private ReportSnapshot moment(String target) {
        var row = published(ReportRules.contentId(target));
        var snapshot = new ReportSnapshot();
        snapshot.setOrigin(ReportSnapshot.Origin.SERVER);
        snapshot.setMomentId(row.getId().toString());
        snapshot.setUserId(row.getUserId());
        snapshot.setContent(row.getContent());
        var display = rows.imageViews(images.listByMomentId(row.getId()));
        snapshot.setImageKeys(display.stream().map(MomentImageView::getObjectKey).filter(Objects::nonNull).toList());
        return snapshot;
    }

    /** 回复的被举报人是回复作者，关联的上级评论及被回复人只作上下文。 */
    private ReportSnapshot comment(String target) {
        var row = comments.selectById(ReportRules.contentId(target));
        if (row == null || !MomentCommentStatus.NORMAL.matches(row.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        published(row.getMomentId());
        var snapshot = new ReportSnapshot();
        snapshot.setOrigin(ReportSnapshot.Origin.SERVER);
        snapshot.setCommentId(row.getId().toString());
        snapshot.setMomentId(row.getMomentId().toString());
        snapshot.setUserId(row.getUserId());
        snapshot.setContent(row.getContent());
        snapshot.setParentId(Objects.toString(row.getParentId(), null));
        snapshot.setReplyToUserId(row.getReplyToUserId());
        return snapshot;
    }

    /** 客户端提供单条消息，标明来源供人工核实。消息原图与证据在提交时一起查库。 */
    private ReportSnapshot message(SubmitReportCommand command) {
        String content = command.getMessageContent();
        if (command.getMessageType() == null || content == null || content.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择被举报的消息");
        }
        if (command.getMessageType() == ReportMessageType.IMAGE && !ImageScene.REPORT.matches(content)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传被举报的消息原图");
        }
        var snapshot = new ReportSnapshot();
        snapshot.setOrigin(ReportSnapshot.Origin.CLIENT);
        snapshot.setUserId(account(command.getTargetUserId()).getUserId());
        snapshot.setMessageType(command.getMessageType());
        snapshot.setContent(content);
        if (command.getSource() == ReportSource.ROOM_MESSAGE) {
            snapshot.setRoomNo(relatedRoom(command.getRoomNo()));
        }
        return snapshot;
    }
}
