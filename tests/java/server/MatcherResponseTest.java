package server;

import java.io.IOException;

public class MatcherResponseTest {
    public static void main(String[] args) throws IOException {
        if (!AuthServiceImpl.decodeResult(0, "True\n")
                || AuthServiceImpl.decodeResult(3, "False\n")) {
            throw new AssertionError("Unexpected match result");
        }
        for (int status : new int[]{0, 2, 3}) {
            for (String reply : new String[]{"", "True", "True\n!", "False\n", "True\n"}) {
                if ((status == 0 && reply.equals("True\n"))
                        || (status == 3 && reply.equals("False\n"))) {
                    continue;
                }
                try {
                    AuthServiceImpl.decodeResult(status, reply);
                    throw new AssertionError("Accepted inconsistent response");
                } catch (IOException expected) {
                    // Invalid responses must be service failures.
                }
            }
        }
        System.out.println("Matcher response tests passed");
    }
}
