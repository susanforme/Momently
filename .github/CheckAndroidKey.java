import java.io.File;
import java.io.IOException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.UnrecoverableKeyException;
import java.util.HexFormat;

// Validate the same JKS or PKCS12 input used by apksigner, without logging credentials.
class CheckAndroidKey {
    public static void main(String[] args) {
        String problem = check(new File(args[0]));
        if (problem != null) {
            System.err.println("::error::" + problem);
            System.exit(1);
        }
    }

    private static String check(File file) {
        try {
            var store = KeyStore.getInstance(file, System.getenv("STORE_PASS").toCharArray());
            var alias = System.getenv("SIGN_ALIAS");
            if (!store.isKeyEntry(alias)) {
                return "ANDROID_KEY_ALIAS does not select a private key in this keystore.";
            }
            if (!(store.getKey(alias, System.getenv("KEY_PASS").toCharArray()) instanceof PrivateKey)) {
                return "ANDROID_KEY_ALIAS must select a signing key.";
            }
            var fingerprint = MessageDigest.getInstance("SHA-256").digest(store.getCertificate(alias).getEncoded());
            System.out.println("Android signing certificate SHA-256: " + HexFormat.of().formatHex(fingerprint));
            return null;
        } catch (UnrecoverableKeyException error) {
            return "ANDROID_KEY_PASSWORD cannot unlock the selected private key.";
        } catch (IOException error) {
            return "Check ANDROID_KEYSTORE_PASSWORD and the integrity of ANDROID_KEYSTORE_BASE64.";
        } catch (Exception error) {
            return "Check ANDROID_KEYSTORE_BASE64. Supply a complete Base64-encoded JKS or PKCS12 file.";
        }
    }
}
