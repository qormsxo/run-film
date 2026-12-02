package dev.runfilm.film.application;

/** 필름·작업이 없거나 편집 토큰이 틀렸을 때. 존재 여부를 드러내지 않도록 둘 다 404로 답한다. */
public class FilmNotFoundException extends RuntimeException {

    public FilmNotFoundException() {
        super("필름을 찾을 수 없습니다");
    }
}
