/**
 * アクセスログ（{@code t_access_logs}）と、その画面（{@code /access-logs}。システム管理者だけ）。
 *
 * <p>記録するのは、ログイン（{@link net.mayuzumi.ams.accesslog.AccessLogRecorder}）と、ログインしている人が画面を見た・フォームを送ったこと
 * （{@link net.mayuzumi.ams.accesslog.AccessLogInterceptor}）。デモの利用状況と、だれが何をしたかの確認に使う。
 *
 * <p>個人の情報を増やさないため、IP アドレスとブラウザーの情報（User-Agent）は記録しない。画面は URL の形
 * （{@code /students/{studentCode}} など）で記録し、学籍番号などの値やクエリー（検索の言葉）は入れない。
 * 訪問の数は、セッション ID のハッシュの先頭（元の ID には戻せない）で数える。
 */
package net.mayuzumi.ams.accesslog;
