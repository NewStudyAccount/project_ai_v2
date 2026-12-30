package com.projectai.scaffoldapp.common.oss;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

public final class CredentialVault {
    private static final SecureRandom RANDOM=new SecureRandom();
    private final String encodedKey;

    public CredentialVault(String encodedKey) { this.encodedKey=encodedKey; }

    public record Keys(String accessKeyId,String secretAccessKey) {
        @Override public String toString() { return "Keys[redacted]"; }
    }

    private Cipher cipher(int operation,long storageId,byte[] iv) throws GeneralSecurityException {
        byte[] key=Base64.getDecoder().decode(encodedKey);
        if (key.length!=32) throw new InvalidKeyException("未配置有效的 OSS 主密钥");
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(operation,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
        cipher.updateAAD(ByteBuffer.allocate(9).put((byte)1).putLong(storageId).array());
        return cipher;
    }

    public byte[] seal(long storageId,Keys keys) throws GeneralSecurityException,IOException {
        byte[] iv=new byte[12];
        RANDOM.nextBytes(iv);
        var payload=new ByteArrayOutputStream();
        try (var out=new DataOutputStream(payload)) {
            out.writeUTF(keys.accessKeyId());
            out.writeUTF(keys.secretAccessKey());
        }
        byte[] sealed=cipher(Cipher.ENCRYPT_MODE,storageId,iv).doFinal(payload.toByteArray());
        return ByteBuffer.allocate(13+sealed.length).put((byte)1).put(iv).put(sealed).array();
    }

    public Keys open(long storageId,byte[] sealed) throws GeneralSecurityException,IOException {
        if (sealed.length<29 || sealed[0]!=1) throw new InvalidKeyException("未知凭据版本");
        var cipher=cipher(Cipher.DECRYPT_MODE,storageId,Arrays.copyOfRange(sealed,1,13));
        try (var data=new DataInputStream(new ByteArrayInputStream(cipher.doFinal(sealed,13,sealed.length-13)))) {
            return new Keys(data.readUTF(),data.readUTF());
        }
    }
}
