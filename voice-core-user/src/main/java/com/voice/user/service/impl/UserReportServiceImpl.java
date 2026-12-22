package com.voice.user.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.bean.ObjectUtils;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserReportMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserReportDO;
import com.voice.user.enums.OutboxFrameType;
import com.voice.user.enums.ReportMessageType;
import com.voice.user.enums.ReportStatus;
import com.voice.user.model.AdminReportQuery;
import com.voice.user.model.AdminReportView;
import com.voice.user.model.ReportAttachment;
import com.voice.user.model.ReportSnapshot;
import com.voice.user.model.command.HandleReportCommand;
import com.voice.user.model.command.SubmitReportCommand;
import com.voice.user.service.BizOutboxPublisher;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.UserReportService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 举报取证与受理回执同事务写入，后台处理只变更处理字段。
 *
 * @author scx
 */
@Service
public class UserReportServiceImpl implements UserReportService {
    /** 举报主表。 */
    @Resource
    private UserReportMapper reports;
    /** 读取事实来源并检查作者。 */
    @Resource
    private ReportSnapshotService snapshots;
    /** 证据只读，不参与资源审核或归属绑定。 */
    @Resource
    private MediaResourceService resources;
    /** 持久化受理消息。 */
    @Resource
    private BizOutboxPublisher outbox;
    /** 统一序列化取证材料和系统消息。 */
    @Resource
    private ObjectMapper json;

    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void submit(SubmitReportCommand command) {
        String details = ReportRules.details(command.getReasonType(), command.getDetails());
        List<String> keys = ReportRules.evidence(command.getObjectKeys());
        ReportSnapshot snapshot = snapshots.capture(command);
        verifyResources(keys, snapshot);

        // 客户端无法指定内容作者、处理字段或消息编号。
        UserReportDO row = command.clone(UserReportDO.class);
        row.setDetails(details);
        row.setStatus(ReportStatus.PENDING);
        row.setTargetUserId(snapshot.getUserId());
        row.setTargetId(switch (command.getSource().getTargetType()) {
            case MOMENT -> snapshot.getMomentId();
            case MOMENT_COMMENT -> snapshot.getCommentId();
            case ROOM -> snapshot.getRoomNo();
            case USER -> snapshot.getUserId();
            case ROOM_MESSAGE, PRIVATE_MESSAGE -> null;
        });
        row.setContentSnapshot(JsonUtils.write(json, snapshot));
        row.setAttachments(JsonUtils.write(json, keys));
        if (reports.insert(row) != 1) {
            throw new BizException(ErrorCode.INTERNAL, "举报保存失败");
        }
        // 待发送记录与举报一同提交，回滚时禁止发回执。
        outbox.enqueue(row.getReporterUserId(), OutboxFrameType.REPORT_RECEIVED, receipt(command.getLanguage()));
    }

    /** 消息原图不占补充证据名额。合并查询后核实每个键，防止数据库不区分大小写产生错误命中。 */
    private void verifyResources(List<String> evidence, ReportSnapshot snapshot) {
        var keys = new LinkedHashSet<>(evidence);
        String original = snapshot.getMessageType() == ReportMessageType.IMAGE ? snapshot.getContent() : null;
        if (original != null) {
            keys.add(original);
        }
        for (var file : resources.list(ImageScene.REPORT, List.copyOf(keys))) {
            ReportRules.requireAvailable(file, original);
            keys.remove(file.getObjectKey());
        }
        if (!keys.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "举报附件不存在");
        }
    }

    /** 回执只表示已受理，不携带被举报人、私聊内容或证据。 */
    private String receipt(String language) {
        String text = "zh".equals(Locale.forLanguageTag(language).getLanguage())
                ? "我们已收到您的举报，感谢您为维护平台秩序做出的努力。我们会在24小时内尽快处理。"
                : "We have received your report. Thank you for helping us maintain a safe and orderly community. "
                + "We will handle your report as soon as possible within 24 hours.";
        return JsonUtils.write(json, Map.of("type", OutboxFrameType.REPORT_RECEIVED.wire(), "content", text));
    }

    @Override
    public OffsetPage<AdminReportView> page(AdminReportQuery query) {
        int page = PageQuery.page(query.getPage());
        int size = Math.min(100, PageQuery.size(query.getSize()));
        var result = reports.page(new Page<>(page, size), query);
        return new OffsetPage<>(ObjectUtils.convertList(result.getRecords(), AdminReportView.class),
                result.getTotal(), page, size);
    }

    @Override
    public AdminReportView detail(long id) {
        UserReportDO row = reports.selectById(id);
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "举报不存在");
        }
        // 查看详情不再依赖用户、动态或房间当前是否还存在。
        var view = row.clone(AdminReportView.class);
        view.setContentSnapshot(JsonUtils.readRequired(json, row.getContentSnapshot(), ReportSnapshot.class));
        view.setAttachments(attachments(row.getAttachments()));
        return view;
    }

    /** 按提交顺序恢复媒体类型，资源失效时仍保留对象键。 */
    private List<ReportAttachment> attachments(String raw) {
        if (raw == null) {
            return List.of();
        }
        List<String> keys = List.of(JsonUtils.readRequired(json, raw, String[].class));
        var types = resources.list(ImageScene.REPORT, keys).stream()
                .collect(Collectors.toMap(MediaResourceDO::getObjectKey, MediaResourceDO::getContentType));
        return keys.stream().map(key -> new ReportAttachment(key, types.get(key))).toList();
    }

    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void handle(HandleReportCommand command) {
        // 以条件更新的结果为准，重复提交不能修改首次处理的备注和人员。
        if (reports.handle(command, AppClock.now()) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "举报不存在或已处理，请刷新后重试");
        }
    }
}
