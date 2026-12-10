package org.springblade.workflow;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

/** MySQL 多 schema Spike 的测试库准备工具。 */
final class WfMySqlSchemaTestSupport {

	private static final String BASE_URL = "jdbc:mysql://127.0.0.1:3306"
		+ "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai";

	private WfMySqlSchemaTestSupport() {
	}

	static void prepareDatabase(String database) throws Exception {
		try (Connection connection = DriverManager.getConnection(BASE_URL, "root", "123456");
			 Statement statement = connection.createStatement()) {
			statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
			statement.execute("CREATE DATABASE `" + database
				+ "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
		}

		SimpleDriverDataSource dataSource = new SimpleDriverDataSource();
		dataSource.setDriverClass(com.mysql.cj.jdbc.Driver.class);
		dataSource.setUrl("jdbc:mysql://127.0.0.1:3306/" + database
			+ "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai");
		dataSource.setUsername("root");
		dataSource.setPassword("123456");
		try (Connection connection = dataSource.getConnection()) {
			ScriptUtils.executeSqlScript(connection,
				new EncodedResource(new ClassPathResource("wf_ms_clean_schema.sql"), StandardCharsets.UTF_8));
		}
	}
}
