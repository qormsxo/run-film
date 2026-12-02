package dev.runfilm.storage;

/** @param key 저장소 안의 위치. 서버가 만든 값이라 사용자 입력이 경로에 섞이지 않는다. */
public record StoredFile(String key, long sizeBytes, String sha256) {
}
