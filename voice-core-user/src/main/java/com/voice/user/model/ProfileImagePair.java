package com.voice.user.model;

/**
 * 同一次资料查询中的头像和个人背景。
 *
 * @author scx
 */
public record ProfileImagePair(
        /** 当前头像。 */ ProfileImageView avatar,
        /** 当前背景。 */ ProfileImageView background) {
}
