package net.mayuzumi.ams.tenant;

import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * コントローラーのメソッドの引数に、ログインしている人の値を渡す。
 *
 * <p>引数の型が {@link CurrentUser} か {@link TenantContext} なら、ログインのフィルター（{@link CurrentUserFilter}）が
 * リクエストの属性（サーバーの中だけの値）に入れたものを渡す。画面から送られた値は使わないので、テナントを入力で変えられない。
 * そのため、この 2 つの引数には注釈を付けない（ArchitectureTest で確かめる）。
 */
class TenantArgumentResolver implements HandlerMethodArgumentResolver {

    /** ログインしている人（{@link CurrentUser}）を入れる、リクエストの属性の名前。 */
    static final String ATTRIBUTE = CurrentUser.class.getName();

    /**
     * オブジェクトの生成（{@link TenantWebConfig} が呼び出す）。
     */
    TenantArgumentResolver() {
    }

    /**
     * この引数に値を渡すかを判定する。
     *
     * @param parameter コントローラーのメソッドの引数
     * @return 型が {@link CurrentUser} か {@link TenantContext} なら {@code true}
     */
    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        Class<?> type = parameter.getParameterType();
        return type == CurrentUser.class || type == TenantContext.class;
    }

    /**
     * 引数に渡す値を返す。
     *
     * @param parameter     コントローラーのメソッドの引数
     * @param mavContainer  使わない
     * @param webRequest    今のリクエスト（属性を読む）
     * @param binderFactory 使わない
     * @return 引数の型が {@link TenantContext} ならテナント、{@link CurrentUser} ならログインしている人
     * @throws IllegalStateException ログインしている人が決まっていないとき（何も見せない）
     */
    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        if (!(webRequest.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST) instanceof CurrentUser user)) {
            // ログインしている人が決まっていなければ、何も見せない
            throw new IllegalStateException("ログインしているユーザーが決まっていません");
        }
        return parameter.getParameterType() == TenantContext.class ? user.tenant() : user;
    }
}
