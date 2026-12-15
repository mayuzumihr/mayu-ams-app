package net.mayuzumi.ams;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 出席管理システムの Web アプリの起動クラス。
 *
 * <p>Spring Boot のアプリとして起動する。{@code @ConfigurationProperties} の設定（{@code ams.*}）の record は、パッケージから探して読む。本番は Cloud Run で動き、開発中は {@code run-local.sh}（local プロファイル）で起動する。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AmsApplication {

	/**
	 * オブジェクトの生成（Spring が呼び出す）。
	 */
	public AmsApplication() {
	}

	/**
	 * アプリを起動する。
	 *
	 * @param args 起動の引数（Spring Boot の設定を渡せる）
	 */
	public static void main(String[] args) {
		SpringApplication.run(AmsApplication.class, args);
	}

}
