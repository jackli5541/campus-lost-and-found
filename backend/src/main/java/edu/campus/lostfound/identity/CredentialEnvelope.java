package edu.campus.lostfound.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEObject;
import com.nimbusds.jose.crypto.RSADecrypter;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import edu.campus.lostfound.common.ApiFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.Map;

import static edu.campus.lostfound.identity.IdentityModels.Credentials;

@Component
class CredentialEnvelope {
    private final RSAKey key;
    private final String keyId;
    private final ObjectMapper json;

    CredentialEnvelope(ObjectMapper json, @Value("${app.identity.private-jwk-path}") String privateKeyPath)
            throws IOException, JOSEException, ParseException {
        this.json = json;
        key = privateKeyPath.isBlank()
                ? new RSAKeyGenerator(2048).generate()
                : RSAKey.parse(Files.readString(Path.of(privateKeyPath)));
        if (!key.isPrivate() || key.size() < 2048) {
            throw new IllegalArgumentException("Authentication requires an RSA private JWK of at least 2048 bits");
        }
        keyId = key.computeThumbprint().toString();
    }

    String keyId() {
        return keyId;
    }

    Map<String, Object> publicKey() {
        return Map.of("kty", "RSA", "n", key.getModulus().toString(), "e", key.getPublicExponent().toString());
    }

    Credentials open(String issuedKeyId, String ciphertext) {
        if (!keyId.equals(issuedKeyId)) {
            throw new ApiFailure(400, "CHALLENGE_UNAVAILABLE", "验证请求已失效，请重新提交");
        }
        if (ciphertext == null || ciphertext.length() > 4096) {
            throw invalidEnvelope();
        }
        try {
            var jwe = JWEObject.parse(ciphertext);
            var header = jwe.getHeader();
            if (!JWEAlgorithm.RSA_OAEP_256.equals(header.getAlgorithm())
                    || !EncryptionMethod.A256GCM.equals(header.getEncryptionMethod())
                    || !keyId.equals(header.getKeyID()) || header.getCompressionAlgorithm() != null) {
                throw invalidEnvelope();
            }
            jwe.decrypt(new RSADecrypter(key));
            var credentials = json.readValue(jwe.getPayload().toBytes(), Credentials.class);
            if (credentials == null) {
                throw invalidEnvelope();
            }
            return credentials;
        } catch (IOException | JOSEException | ParseException | IllegalArgumentException exception) {
            throw invalidEnvelope();
        }
    }

    static ApiFailure invalidEnvelope() {
        return new ApiFailure(400, "CREDENTIAL_ENVELOPE_INVALID", "验证信息无效，请重新提交");
    }
}
