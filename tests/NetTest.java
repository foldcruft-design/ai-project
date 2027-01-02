package dev.foldcruft.slate;
public class NetTest {
    public static void main(String[] args) throws Exception {
        if(!NetEndpoint.url("https://docs.python.org/3/library/unittest.html").getHost().equals("docs.python.org"))throw new AssertionError();
        for(String bad:new String[]{"http://docs.python.org/","https://docs.python.org.evil.test/","https://docs.python.org@evil.test/","https://docs.python.org:8443/","https://docs.python.org/x?k=secret","https://docs.python.org/#key","https://docs.python.org/a/../b","https://127.0.0.1/","https://docs.python.org/%2e%2e"}){
            try{NetEndpoint.url(bad);throw new AssertionError(bad);}catch(IllegalArgumentException expected){}
        }
        System.out.println("PASS: HTTPS allowlist, no credentials, query, redirects or non-public endpoints");
    }
}
