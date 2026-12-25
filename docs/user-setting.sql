-- 用户默认图。手工在 voice 库执行。启动时不建表。
ALTER TABLE user_setting
  ADD COLUMN default_background_key VARCHAR(128) NULL COMMENT '默认背景图对象键。无可见背景时按当前配置展示' AFTER ip_register_limit,
  ADD COLUMN default_moment_key VARCHAR(128) NULL COMMENT '默认动态图对象键' AFTER default_background_key,
  ADD COLUMN default_avatar_male_key VARCHAR(128) NULL COMMENT '男生默认头像对象键。无可见头像时按性别展示' AFTER default_moment_key,
  ADD COLUMN default_avatar_female_key VARCHAR(128) NULL COMMENT '女生默认头像对象键。无可见头像时按性别展示' AFTER default_avatar_male_key,
  ADD COLUMN default_avatar_undisclosed_key VARCHAR(128) NULL COMMENT '不愿透露性别时的默认头像对象键。没有性别时也用这张' AFTER default_avatar_female_key;
