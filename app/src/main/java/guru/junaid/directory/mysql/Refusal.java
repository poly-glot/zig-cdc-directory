package guru.junaid.directory.mysql;

public class Refusal extends RuntimeException {

    Refusal(String message) {
        super(message);
    }
}
