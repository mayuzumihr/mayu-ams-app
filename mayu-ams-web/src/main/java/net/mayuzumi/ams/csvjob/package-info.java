/**
 * CSV の処理（出席率リストの CSV、ファイル操作の一括の処理）に共通の部品。
 *
 * <p>同じ人は同時に 1 つ（{@link net.mayuzumi.ams.csvjob.CsvUserLock}）、インスタンスで同時にする数の枠
 * （{@link net.mayuzumi.ams.csvjob.CsvLimiter}・{@link net.mayuzumi.ams.csvjob.CsvAdmission}）、
 * 進み具合と区切りの大きさ（{@link net.mayuzumi.ams.csvjob.CsvProgress}）、
 * 画面のダイアログとのやりとり（{@link net.mayuzumi.ams.csvjob.CsvWatch}・{@link net.mayuzumi.ams.csvjob.CsvJobController}）、
 * 始められないときの文（{@link net.mayuzumi.ams.csvjob.CsvMessages}）。
 * 2026-12-02 に {@code report} パッケージから移し、処理の種類（{@link net.mayuzumi.ams.csvjob.CsvKind}）で数え分ける形にした。
 */
package net.mayuzumi.ams.csvjob;
