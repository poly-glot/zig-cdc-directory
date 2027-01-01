package guru.junaid.directory.mysql;

public class Refusal extends RuntimeException {

    public Refusal(String message) {
        super(message);
    }
}
