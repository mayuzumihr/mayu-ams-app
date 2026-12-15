package net.mayuzumi.ams.tenant;

import java.util.List;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC の設定。コントローラーの引数に、ログインしている人とテナントを渡せるようにする（{@link TenantArgumentResolver}）。
 */
@Configuration
class TenantWebConfig implements WebMvcConfigurer {

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     */
    TenantWebConfig() {
    }

    /**
     * 引数の解決に {@link TenantArgumentResolver} を足す。
     *
     * @param resolvers Spring MVC の引数の解決の一覧（ここに足す）
     */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new TenantArgumentResolver());
    }
}
