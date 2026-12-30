package com.projectai.scaffoldapp.common.oss;

import java.io.*;
import java.net.*;
import java.time.Duration;
import java.util.*;
import org.apache.hc.client5.http.DnsResolver;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.*;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

public final class S3StorageClient implements AutoCloseable {
    private final S3Client client;
    private final String bucket;

    public S3StorageClient(URI endpoint,String bucket,String region,boolean path,CredentialVault.Keys keys) {
        this.bucket=bucket;
        String host=path?endpoint.getHost():bucket+"."+endpoint.getHost();
        var http=Apache5HttpClient.builder()
            .connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(60))
            .proxyConfiguration(ProxyConfiguration.builder().useEnvironmentVariableValues(false)
                    .useSystemPropertyValues(false).build())
            .dnsResolver(new TrustedHost(host));
        client=S3Client.builder().httpClientBuilder(http).endpointOverride(endpoint)
            .region(Region.of(region)).forcePathStyle(path).crossRegionAccessEnabled(false)
            .credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(keys.accessKeyId(),keys.secretAccessKey())))
            .overrideConfiguration(c->c.apiCallTimeout(Duration.ofSeconds(90))
                .retryStrategy(software.amazon.awssdk.retries.StandardRetryStrategy.builder().maxAttempts(1).build()))
            .build();
    }

    // 仅对部署方明确登记的字面 IP 允许内网访问。DNS 检查在连接时执行。
    private record TrustedHost(String expected) implements DnsResolver {
        public InetAddress[] resolve(String host) throws UnknownHostException {
            if (!expected.equalsIgnoreCase(host)) throw new UnknownHostException("目标未登记");
            var addresses=InetAddress.getAllByName(host);
            for (var a:addresses) {
                if (host.equals(a.getHostAddress())) continue;
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                        || a.isSiteLocalAddress() || a.isMulticastAddress()
                        || a instanceof Inet6Address && (a.getAddress()[0]&0xfe)==0xfc)
                    throw new UnknownHostException("拒绝未经登记的内部地址");
            }
            return addresses;
        }
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            resolve(host);
            return host;
        }
    }

    public void put(String key,String type,long size,InputStream data) {
        client.putObject(b->b.bucket(bucket).key(key).contentType(type),RequestBody.fromInputStream(data,size));
    }

    public void delete(String key) {
        try { client.deleteObject(b->b.bucket(bucket).key(key)); }
        catch (NoSuchKeyException missing) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.DEBUG,"对象已不存在",missing);
        }
    }

    public void probe(String key) throws IOException {
        byte[] data={79,83,83};
        try {
            put(key,"application/octet-stream",data.length,new ByteArrayInputStream(data));
            try (var in=client.getObject(b->b.bucket(bucket).key(key))) {
                if (!Arrays.equals(data,in.readNBytes(data.length+1))) throw new IOException("探测内容不符");
            }
        } catch (RuntimeException | IOException failure) {
            try { delete(key); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
        delete(key);
    }

    public void close() { client.close(); }
}
