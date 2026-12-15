/**
 * 立場の設定（{@code /settings/roles}、システム管理者だけ）。
 *
 * <p>立場（{@code t_user_roles}）の名前・表示順と、4 つの権限の列、出席率リストで必ず選ぶ属性の範囲を、そのまま編集する。
 * ログインや画面の判定で立場を読むのは tenant パッケージ（{@code RoleDirectory}・{@code Role}）。
 */
package net.mayuzumi.ams.role;
