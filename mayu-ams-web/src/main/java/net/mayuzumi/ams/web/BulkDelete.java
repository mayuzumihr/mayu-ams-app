package net.mayuzumi.ams.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一覧でまとめて削除するときの、選んだ値の整理と結果のまとめ。
 *
 * <p>一覧の各行のチェックボックスで選んだものを、見出しの「削除」ボタン 1 回で削除する画面
 * （講義担当・実施日・時限・履修者、ID サービスのアカウント、属性・選択肢・木・出席区分・立場）で使う。
 * 1 回の削除ごとに新しく作り、削除できたものの数と、削除できなかったものとその理由を集める。
 *
 * <p>削除できなかったものは飛ばして残りを削除し、理由ごとに「A, B は、（理由）」の 1 行にまとめる
 * （{@link #errors()}・{@link #message(String)}）。理由の行は、はじめにその理由が出た順に並べる。
 */
public final class BulkDelete {

    private int removed;
    // 理由 → 削除できなかったもの（理由を出す順に並べる）
    private final Map<String, List<String>> skipped = new LinkedHashMap<>();

    /**
     * 空の結果を作る。
     */
    public BulkDelete() {
    }

    /**
     * 画面から送られた、選んだ値を整理する。
     *
     * <p>前後の空白を除き、空の値を外し、大文字・小文字だけが違う重複を 1 つにする（コードは大文字・小文字を区別しないため）。
     * 並びは選んだ順のままで、重複したときは最初の値を残す。
     *
     * @param values 送られた値（チェックボックスの値）。{@code null} のときは何も選んでいないとみなす
     * @return 整理した値。何も残らなければ空のリスト（{@code null} は返さない）
     */
    public static List<String> selected(List<String> values) {
        List<String> result = new ArrayList<>();
        if (values == null) {
            return result;
        }
        for (String value : values) {
            String v = value == null ? "" : value.strip();
            if (!v.isEmpty() && result.stream().noneMatch(r -> r.equalsIgnoreCase(v))) {
                result.add(v);
            }
        }
        return result;
    }

    /**
     * 1 つ削除したことを数える。
     */
    public void removed() {
        removed++;
    }

    /**
     * 削除しなかったものを、その理由とともに記録する。
     *
     * @param item   削除しなかったもの（画面に出す形。コードや「2026-10-05 1 限」など）
     * @param reason 削除しなかった理由（「〜ため、削除できませんでした。」など、文の終わりまで）。同じ理由のものは 1 行にまとめる
     */
    public void skip(String item, String reason) {
        skipped.computeIfAbsent(reason, r -> new ArrayList<>()).add(item);
    }

    /**
     * 削除できた数を返す。
     *
     * @return {@link #removed()} を呼んだ回数
     */
    public int removedCount() {
        return removed;
    }

    /**
     * 削除できなかったものを、理由ごとに 1 行ずつにした文を返す。
     *
     * @return 「A, B は、（理由）」の形の行。理由がはじめて出た順に並べる。削除できなかったものがなければ空のリスト
     */
    public List<String> errors() {
        return skipped.entrySet().stream()
                .map(e -> String.join(", ", e.getValue()) + " は、" + e.getKey())
                .toList();
    }

    /**
     * 削除の結果を、画面の上に出す 1 つのメッセージにする。
     *
     * @param done 削除できたことを知らせる文（「3 件を削除しました。」など）
     * @return {@code done} のあとに、{@link #errors()} の行を空白でつなげた文
     */
    public String message(String done) {
        List<String> lines = new ArrayList<>();
        lines.add(done);
        lines.addAll(errors());
        return String.join(" ", lines);
    }
}
