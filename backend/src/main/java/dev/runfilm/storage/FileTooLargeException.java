package dev.runfilm.storage;

/** 저장하면서 센 실제 바이트 수가 상한을 넘었을 때 */
public class FileTooLargeException extends RuntimeException {

    public FileTooLargeException(String message) {
        super(message);
    }
}
