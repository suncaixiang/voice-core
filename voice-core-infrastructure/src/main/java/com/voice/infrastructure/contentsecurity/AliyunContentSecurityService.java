package com.voice.infrastructure.contentsecurity;

import com.aliyun.green20220302.models.ImageModerationRequest;
import com.aliyun.green20220302.models.ImageModerationResponse;
import com.aliyun.green20220302.models.ImageModerationResponseBody;
import com.aliyun.green20220302.models.ImageModerationResponseBody.ImageModerationResponseBodyData;
import com.aliyun.green20220302.models.ImageModerationResponseBody.ImageModerationResponseBodyDataResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.voice.common.text.JsonUtils;
import com.voice.infrastructure.contentsecurity.enums.ModerationStatus;
import com.voice.infrastructure.contentsecurity.model.ImageModerationResult;
import com.voice.infrastructure.web.PublicHttps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 阿里云内容安全 2.0 同步图片审核。连接失败最多再试一次，读超时不重试。
 *
 * @author scx
 */
public class AliyunContentSecurityService implements ContentSecurityService {
    private static final Logger log = LoggerFactory.getLogger(AliyunContentSecurityService.class);
    private static final int URL_LIMIT = 4096;
    private final ObjectMapper json;
    private final ImageModerator moderator;
    private final String service;

    /**
     * @param json      项目统一的 JSON 工具
     * @param moderator 单例客户端。为空表示当前环境不能审核
     * @param service   审核服务名
     */
    public AliyunContentSecurityService(ObjectMapper json, ImageModerator moderator, String service) {
        this.json = json;
        this.moderator = moderator;
        // 没配服务名时用国际站默认同步接口，避免空服务名打到错误产品。
        this.service = service == null || service.isBlank() ? "postImageCheckByVL_global" : service.strip();
    }

    /**
     * 审核一张图片。任何失败都不会返回通过。
     */
    @Override
    public ImageModerationResult moderateImage(String imageUrl, String dataId) {
        long started = System.nanoTime();
        // 当前环境没启用审核，结果必须是不可用，不能自动通过。
        if (moderator == null) {
            return finish(ModerationStatus.UNAVAILABLE, "", List.of(), "", started, "内容安全配置不可用");
        }
        // 业务编号会进审核请求，空值按拒绝，不把 null 送出去。
        String id = dataId == null ? "" : dataId.strip();
        // 特殊字符会被对端拒绝或写进日志，这里先按图片拒绝。
        if (!id.matches("[A-Za-z0-9._-]{1,64}")) {
            return finish(ModerationStatus.REJECT, "", List.of(), "", started, "业务编号不正确");
        }
        String urlError = urlError(imageUrl);
        // 内网和非法地址不送审。失败按拒绝，避免把元数据地址交给内容安全去拉。
        if (urlError != null) {
            return finish(ModerationStatus.REJECT, "", List.of(), "", started, urlError);
        }
        String url = imageUrl.strip();
        ImageModerationRequest request = new ImageModerationRequest();
        request.setService(service);
        try {
            request.setServiceParameters(parameters(url, id));
        } catch (Exception ex) {
            // 参数写不成 JSON 时没有请求可发，按不可用，不当成图片通过。
            log.warn("图片审核参数无法序列化 dataId={}", id);
            return finish(ModerationStatus.UNAVAILABLE, "", List.of(), "", started, "内容安全请求失败");
        }
        try {
            ImageModerationResponse response = call(request);
            return decide(response, id, started);
        } catch (Exception ex) {
            // 权限不足和网络失败都是不可用。文案分开，方便区分配置问题和临时故障。
            String message = permissionDenied(ex) ? "内容安全权限不足" : "内容安全调用失败";
            log.warn("图片审核调用失败 dataId={} host={} reason={}", id, host(url), safeReason(ex));
            return finish(ModerationStatus.UNAVAILABLE, "", List.of(), "", started, message);
        }
    }

    private ImageModerationResponse call(ImageModerationRequest request) throws Exception {
        try {
            return moderator.moderate(request);
        } catch (Exception first) {
            // 只重试连接失败。读超时可能对端已经在审，再打一次会重复计费。
            if (!connectFailure(first) || readTimeout(first)) {
                throw first;
            }
            log.warn("图片审核连接失败，重试一次");
            return moderator.moderate(request);
        }
    }

    private ImageModerationResult decide(ImageModerationResponse response, String dataId, long started) {
        // 没有响应体时不能当成通过。
        ImageModerationResponseBody body = response == null ? null : response.getBody();
        // 非 200 表示这次没审完，不能放行。
        if (body == null || body.getCode() == null || body.getCode() != 200) {
            Integer code = body == null ? null : body.getCode();
            String requestId = body == null ? "" : body.getRequestId();
            log.warn("图片审核未完成 dataId={} code={} requestId={}", dataId, code, requestId);
            // 地址本身无效，重试也不会通过，按拒绝。
            if (code != null && (code == 400 || code == 404 || code == 408)) {
                return finish(ModerationStatus.REJECT, "", List.of(), requestId, started, "图片地址无效");
            }
            // 对端故障按不可用，不能把没审完的图放行。
            return finish(ModerationStatus.UNAVAILABLE, "", List.of(), requestId, started, "内容安全调用失败");
        }
        ImageModerationResponseBodyData data = body.getData();
        // 没有风险等级时按空串，后面不会把它当成通过。
        String riskLevel = data == null || data.getRiskLevel() == null ? "" : data.getRiskLevel().strip().toLowerCase(Locale.ROOT);
        List<String> labels = labels(data);
        String requestId = body.getRequestId();
        // 无风险和低风险才通过。中高风险和空风险等级都拒绝。
        if ("none".equals(riskLevel) || "low".equals(riskLevel)) {
            log.info("图片审核通过 dataId={} riskLevel={} requestId={} elapsedMs={}", dataId, riskLevel, requestId, millis(started));
            return finish(ModerationStatus.PASS, riskLevel, labels, requestId, started, "通过");
        }
        log.info("图片审核拒绝 dataId={} riskLevel={} labels={} requestId={} elapsedMs={}", dataId, riskLevel, labels, requestId, millis(started));
        return finish(ModerationStatus.REJECT, riskLevel, labels, requestId, started, "图片未通过审核");
    }

    /** 审核请求仅发送图片地址和审核编号，不向日志回显原始 JSON。 */
    private String parameters(String imageUrl, String dataId) {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("imageUrl", imageUrl);
        parameters.put("dataId", dataId);
        return JsonUtils.write(json, parameters);
    }

    private static List<String> labels(ImageModerationResponseBodyData data) {
        // 没有结果列表时不编造标签。
        if (data == null || data.getResult() == null) {
            return List.of();
        }
        List<String> labels = new ArrayList<>();
        for (ImageModerationResponseBodyDataResult item : data.getResult()) {
            // 缺标签的条目不能展示给运营。
            if (item == null || item.getLabel() == null) {
                continue;
            }
            String label = item.getLabel().strip();
            // nonLabel 是对端表示没有命中的占位，不是违规标签。
            if (label.isEmpty() || "nonLabel".equalsIgnoreCase(label) || "nonLabel_lib".equalsIgnoreCase(label)) {
                continue;
            }
            labels.add(label);
        }
        return labels;
    }

    private static String urlError(String imageUrl) {
        // 只解析 IP 形式的主机。普通域名留给内容安全去拉，避免每次审核都查 DNS。
        if (PublicHttps.parse(imageUrl, URL_LIMIT, false) == null) {
            return "图片地址无效";
        }
        return null;
    }

    private static boolean connectFailure(Throwable error) {
        Throwable current = error;
        // 失败原因可能包在 cause 里，只看最外层会把连接失败当成不可重试。
        while (current != null) {
            if (current instanceof ConnectException || current instanceof UnknownHostException) {
                return true;
            }
            String name = current.getClass().getName();
            // 阿里云 SDK 的连接超时不一定是 JDK 的 ConnectException。
            if (name.contains("ConnectTimeout") || name.contains("ConnectException")) {
                return true;
            }
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
            // 有的客户端只在消息里写连接失败，类型仍是普通异常。
            if (message.contains("connect timed out") || message.contains("connection refused") || message.contains("unknownhost")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean readTimeout(Throwable error) {
        Throwable current = error;
        // 读超时包在 cause 里。只看最外层会把它当成可重试的连接失败。
        while (current != null) {
            if (current instanceof SocketTimeoutException) {
                String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
                // 消息里带 connect 的是连接超时，要重试；纯读超时不重试。
                if (message.contains("connect")) {
                    return false;
                }
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean permissionDenied(Throwable error) {
        Throwable current = error;
        // 权限错误包在 cause 里，文案要和网络失败分开。
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage();
            if (message.contains("Forbidden") || message.contains("NoPermission") || message.contains("403")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String safeReason(Throwable error) {
        String name = error.getClass().getSimpleName();
        // 先看权限和读超时，避免同一次失败被记成连接问题。
        if (permissionDenied(error)) {
            return "permission";
        }
        if (readTimeout(error)) {
            return "read-timeout";
        }
        if (connectFailure(error)) {
            return "connect";
        }
        return name;
    }

    private static String host(String url) {
        try {
            String host = URI.create(url).getHost();
            // 日志只留主机名。没有主机时不把整段地址打出来。
            return host == null ? "invalid" : host;
        } catch (IllegalArgumentException ex) {
            // 地址解析不了时日志仍要有位置，但不把异常抛回审核结果。
            return "invalid";
        }
    }

    private ImageModerationResult finish(ModerationStatus status, String riskLevel, List<String> labels, String requestId,
                                         long started, String message) {
        return ImageModerationResult.of(status, riskLevel, labels, requestId, millis(started), message);
    }

    private static long millis(long started) {
        return (System.nanoTime() - started) / 1_000_000L;
    }
}
