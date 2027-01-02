package dev.foldcruft.slate;
import java.net.*;
import java.util.*;
final class NetEndpoint {
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList(
        "docs.python.org","docs.rs","developer.mozilla.org","nodejs.org","www.sqlite.org","pypi.org","registry.npmjs.org"));
    static URL url(String raw) throws Exception {
        if(raw==null || raw.length()>1500)throw new IllegalArgumentException("Некорректный URL");
        URI u=new URI(raw);
        if(!"https".equals(u.getScheme()) || !HOSTS.contains(u.getHost()) ||
            u.getRawUserInfo()!=null || u.getRawQuery()!=null || u.getRawFragment()!=null ||
            (u.getPort()!=-1 && u.getPort()!=443) || u.getRawPath()==null ||
            !u.getRawPath().matches("/[a-zA-Z0-9._~/-]*") || u.getRawPath().contains(".."))
            throw new IllegalArgumentException("Разрешены только открытые HTTPS-документы и метаданные из списка");
        return u.toURL();
    }
}
