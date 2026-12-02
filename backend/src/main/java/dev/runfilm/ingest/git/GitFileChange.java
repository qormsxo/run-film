package dev.runfilm.ingest.git;

import java.util.Objects;

/**
 * 커밋 하나에서 파일 하나가 바뀐 내용.
 *
 * @param path           바뀐 뒤 경로. 삭제된 파일이면 삭제 전 경로.
 * @param oldPath        이름이 바뀌었거나 복사된 경우의 원래 경로. 그 외에는 null.
 * @param binary         바이너리 파일이면 true. 이때 줄 수와 patch는 비어 있다.
 * @param patch          unified diff 텍스트. 끄거나 바이너리면 null.
 * @param patchTruncated patch가 설정한 길이에서 잘렸으면 true
 */
public record GitFileChange(
        ChangeType changeType,
        String path,
        String oldPath,
        int insertions,
        int deletions,
        boolean binary,
        String patch,
        boolean patchTruncated) {

    public GitFileChange {
        Objects.requireNonNull(changeType, "changeType");
        Objects.requireNonNull(path, "path");
    }
}
