package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.service.SensitiveWordService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.util.RoomLookups;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.service.MediaResourceService;
import com.voice.user.util.Introductions;

/**
 * 创建房间时的房主、封面和简介校验。
 *
 * @author scx
 */
final class RoomOwnerSupport {
    /** 房主账号。 */
    private final UserAccountMapper accounts;
    /** 房间资料。 */
    private final RoomInfoMapper rooms;
    /** 封面资源。 */
    private final MediaResourceService resources;
    /** 房间名和简介里的屏蔽词。 */
    private final SensitiveWordService sensitiveWords;

    RoomOwnerSupport(UserAccountMapper accounts, RoomInfoMapper rooms,
            MediaResourceService resources, SensitiveWordService sensitiveWords) {
        this.accounts = accounts;
        this.rooms = rooms;
        this.resources = resources;
        this.sensitiveWords = sensitiveWords;
    }

    /**
     * 只有资料完成的普通用户能当房主。
     *
     * @param userId 8 位用户号
     * @return 房主账号
     */
    UserAccountDO requireOwner(String userId) {
        // 空用户号和查不到账号都按未登录拒绝。
        UserAccountDO owner = RoomLookups.requireAccount(accounts, userId);
        // 游客、封禁和资料未完成不能当房主，避免未完成资料建出公开房间。
        if (!AccountType.REGULAR.matches(owner.getAccountType()) || !AccountStatus.NORMAL.matches(owner.getStatus())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE, "资料未完成，不能创建房间");
        }
        return owner;
    }

    /**
     * 客户端只要曾经建过就拒绝。后台只拦未解散的。
     *
     * @param ownerUserId 房主 8 位用户号
     * @param adminCreate 后台代建
     */
    void rejectIfOwnerBlocked(String ownerUserId, boolean adminCreate) {
        // 后台代建只拦还开着的房间，已解散的可以再代建一间。
        if (adminCreate) {
            if (rooms.countActiveByOwner(ownerUserId) > 0) {
                throw new BizException(ErrorCode.ROOM_EXISTS);
            }
            return;
        }
        // 客户端一人一生只能建一次，解散后也不能再建。
        if (rooms.countByOwner(ownerUserId) > 0) {
            throw new BizException(ErrorCode.ROOM_EXISTS);
        }
    }

    /**
     * 客户端封面必填。后台代建可空。
     *
     * @param coverKey    封面对象键
     * @param adminCreate 后台代建
     * @return 刚上传的封面，代建未传时为空
     */
    MediaResourceDO bindCover(String coverKey, boolean adminCreate) {
        // 后台代建允许先不传封面；客户端必须带刚上传的图。
        if (coverKey == null || coverKey.isBlank()) {
            if (adminCreate) {
                return null;
            }
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传封面");
        }
        return requireUploadedCover(coverKey);
    }

    /**
     * 简介可选。空白存空。先按原文限制长度，再替换屏蔽词。
     *
     * @param raw 用户提交的简介
     * @return 可写入的简介
     */
    String introduction(String raw) {
        String introduction = Introductions.limit(raw);
        // 空白简介不送去替换屏蔽词，库里就存空。
        if (introduction == null) {
            return null;
        }
        return sensitiveWords.mask(introduction);
    }

    /**
     * 创建时抄房主国家。资料完成的账号必须有国家。
     *
     * @param countryCode 国家 ISO alpha2
     * @return 国家代码
     */
    static String country(String countryCode) {
        // 房间国家从房主抄来，资料完成却没有国家时不能建房。
        if (countryCode == null || countryCode.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家不正确");
        }
        return countryCode;
    }

    /**
     * 必须是刚上传、尚未审核的房间封面。
     */
    private MediaResourceDO requireUploadedCover(String coverKey) {
        // 头像、动态图和运营图不能当作房间封面。
        if (!ImageScene.ROOM_COVER.matches(coverKey)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        MediaResourceDO resource = resources.find(ImageScene.ROOM_COVER, coverKey);
        // 只有刚上传、还没进审核的图能绑到新房间，已通过或已拒绝的不能复用。
        if (resource == null || !MediaResourceStatus.UPLOADED.matches(resource.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        return resource;
    }
}
