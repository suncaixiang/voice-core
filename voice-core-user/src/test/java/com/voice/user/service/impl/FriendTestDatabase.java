package com.voice.user.service.impl;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 使用交付的存量库建表和分批回填脚本准备独立的好友测试数据。
 *
 * @author scx
 */
final class FriendTestDatabase {
    private FriendTestDatabase() {
    }

    /** Maven 从模块启动，IDE 也可以从 Core 仓库根目录启动。 */
    static void migrate(DataSource pool) {
        Path docs = Path.of("docs");
        if (!Files.exists(docs.resolve("upgrade-user-friend.sql"))) {
            docs = Path.of("..", "docs");
        }
        // 三段脚本必须复用一个连接，让回填读取本次测试指定的用户号范围。
        var range = "SET @first_user_id = '00000000'; SET @last_user_id = '99999999';";
        var scripts = new ResourceDatabasePopulator(new FileSystemResource(docs.resolve("upgrade-user-friend.sql")),
                new ByteArrayResource(range.getBytes(StandardCharsets.UTF_8)),
                new FileSystemResource(docs.resolve("rebuild-user-friend.sql")));
        scripts.setSqlScriptEncoding(StandardCharsets.UTF_8.name());
        scripts.execute(pool);
    }
}
