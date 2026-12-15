package net.mayuzumi.ams;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	MySQLContainer mySqlContainer() {
		// 本番（VM の MySQL 8.4）と同じ版に固定する（latest だと、新しい版の既定値の変化をテストで見落とす）。
		// 照合順序は VM（infra/db-vm/remote/install_mysql.sh）と同じにする
		return new MySQLContainer(DockerImageName.parse("mysql:8.4")).withDatabaseName("mayu_ams_app")
				.withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci");
	}

}
