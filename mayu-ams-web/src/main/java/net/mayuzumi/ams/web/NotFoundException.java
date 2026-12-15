package net.mayuzumi.ams.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 見つからないときの例外（HTTP の 404）。
 *
 * <p>他のテナントのコードを指定されたときや、見る権限のないデータ（担当していない講義など）を指定されたときも、
 * 存在しないものとして 404 にする（403 にすると、存在することが分かってしまう）。
 * エラー画面には詳細を出さない。
 */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class NotFoundException extends RuntimeException {

    /**
     * 例外を作る（メッセージは持たない、画面にも出さない）。
     */
    public NotFoundException() {
    }
}
