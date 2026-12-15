/**
 * ユーザーの管理（{@code /users}、システム管理者だけ）：ユーザーと、ログインに使う ID サービスのアカウント。
 *
 * <p>ログインできるのは、ID サービスのアカウント（{@code t_user_identities}）を登録したユーザーだけ。
 * ログインのときの読み書きは tenant パッケージの {@code UserDirectory} が行い、ここは管理の画面と CSV ファイルの読み書きだけを扱う。
 */
package net.mayuzumi.ams.user;
