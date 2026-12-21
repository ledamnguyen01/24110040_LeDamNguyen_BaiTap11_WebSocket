package vn.iotstar.exception;

public class ConversationClosedException extends RuntimeException {
    public ConversationClosedException(String message) {
        super(message);
    }
}
