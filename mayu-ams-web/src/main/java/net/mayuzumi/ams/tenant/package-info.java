/**
 * ログイン、テナント、立場と、DB の唯一の入口。
 *
 * <p>DB は必ず {@link net.mayuzumi.ams.tenant.TenantJdbc} を通して使う（{@code JdbcClient} を直接使えるのはこのパッケージだけ）。
 * ログインしている人は {@link net.mayuzumi.ams.tenant.CurrentUser}、そのテナントは {@link net.mayuzumi.ams.tenant.TenantContext} で、
 * ログインの処理が決め、コントローラーの引数に渡す（{@code TenantArgumentResolver}）。{@code TenantContext} は、このパッケージの中でだけ作れる。
 *
 * <p>ログインは、アプリ自身が ID サービス（OIDC）で行う。ログイン画面はテナントごと（{@code /login/{テナントコード}}）で、
 * ID サービスのアカウント（{@code t_user_identities}）で本人を確かめる。リクエストのたびに、ログインの登録とユーザーを DB から読み直す。
 * 操作がなく 30 分たったとき（{@code server.servlet.session.timeout}）と、ログインから 8 時間たったとき（{@code ams.login.max-duration}）に、ログインが切れる。
 *
 * <p>立場でできることは、立場の列を直接読まず、操作の名前（{@link net.mayuzumi.ams.tenant.Permission}）で聞く。
 * 列と操作の対応は {@link net.mayuzumi.ams.tenant.Role#can(Permission)} の 1 か所だけに書く。
 */
package net.mayuzumi.ams.tenant;
