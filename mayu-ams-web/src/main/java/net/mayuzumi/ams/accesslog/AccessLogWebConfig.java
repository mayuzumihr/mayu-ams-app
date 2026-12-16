package net.mayuzumi.ams.accesslog;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC の設定。画面の処理のあとに、アクセスログを記録する（{@link AccessLogInterceptor}）。
 */
@Configuration
class AccessLogWebConfig implements WebMvcConfigurer {

    private final AccessLogRecorder recorder;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param recorder アクセスログを記録する部品
     */
    AccessLogWebConfig(AccessLogRecorder recorder) {
        this.recorder = recorder;
    }

    /**
     * アクセスログの記録を足す。
     *
     * @param registry Spring MVC の処理の前後に呼ぶ部品の一覧（ここに足す）
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AccessLogInterceptor(recorder));
    }
}
