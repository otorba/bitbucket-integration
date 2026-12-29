package reviews.bitbucket;

import com.intellij.credentialStore.*;
import com.intellij.ide.passwordSafe.PasswordSafe;
import java.util.Arrays;

public final class AccountToken {
    public static String load(String server, char[] supplied) {
        var credentials = new CredentialAttributes("Bitbucket Reviews — " + Bitbucket.server(server));
        var safe = PasswordSafe.getInstance();
        if (supplied != null && supplied.length > 0) {
            try {
                var token = new String(supplied).strip();
                safe.set(credentials, new Credentials("personal-token", token));
                return token;
            } finally {
                Arrays.fill(supplied, '\0');
            }
        }
        var existing = safe.get(credentials);
        return existing == null ? null : existing.getPasswordAsString();
    }
}
