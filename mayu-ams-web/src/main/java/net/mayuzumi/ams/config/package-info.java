/**
 * 開発用の起動（local プロファイル）の設定。
 *
 * <p>Cloud Shell での開発用に、すべてのアクセスを通す（{@link net.mayuzumi.ams.config.LocalSecurityConfig}）。
 * Cloud Run の中では起動を止める。本番のセキュリティの設定は tenant パッケージ（{@code LoginSecurityConfig}）にある。
 */
package net.mayuzumi.ams.config;
