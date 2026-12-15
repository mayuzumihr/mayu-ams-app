/**
 * 講義（{@code /lectures}）：講義の一覧・詳細・登録、講義担当、履修者、実施日・時限。
 *
 * <p>講義を見られるか・変えられるかは {@link net.mayuzumi.ams.lecture.LectureGuard} で決める（立場の権限レベルと、講義担当かどうか。
 * 見られない講義は 404、見られるが変えられない講義を変えようとしたら 403）。実施日・時限、出席、履修者の追加・削除と出席の CSV は、
 * その講義を変えられる人ができる。見るだけの講義の画面には、入力欄とボタンを出さない。
 *
 * <p>出席の入力・一覧・CSV は {@code attendance} パッケージ（2026-12-14 に分けた。このパッケージの {@link net.mayuzumi.ams.lecture.LectureGuard}・
 * 実施日・時限・履修者のリポジトリを使う）。講義の詳細の実施日・時限の一覧は 1 か月ごとに出す（{@link net.mayuzumi.ams.lecture.PeriodMonths}）。
 * 同時に書き込まれて DB が「やり直して」と返したら、トランザクションごとやり直す（{@link net.mayuzumi.ams.lecture.ConflictRetry}）。
 */
package net.mayuzumi.ams.lecture;
