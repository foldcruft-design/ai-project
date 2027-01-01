package dev.foldcruft.slate;
import java.net.URI;

/** Only an explicitly chosen HTTPS API base; credentials never follow redirects. */
final class ApiEndpoint {
    static String base(String raw) {
        try {
            URI uri=new URI(raw.trim());
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null ||
                uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null ||
                !uri.getRawPath().matches("(/[A-Za-z0-9._~-]+)*/?") ||
                uri.getRawPath().contains("..")) throw new Exception();
            String path=uri.getRawPath().replaceAll("/+$","");
            path=path.replaceFirst("/(?:chat/completions|models)$","");
            if(path.equals("/login")||path.equals("/chat"))throw new Exception();
            return "https://"+uri.getRawAuthority()+path;
        }catch(Exception e){throw new IllegalArgumentException("Нужен HTTPS Base URL без ключа, параметров или ссылки входа");}
    }
    static String error(int status){
        switch(status){
            case 400:return "400 · Проверь ID модели и формат запроса";
            case 401:return "401 · Ключ не принят. Проверь его и адрес сервера";
            case 403:return "403 · Нет доступа к модели или сервису";
            case 404:return "404 · Проверь Base URL и ID модели";
            case 402:return "402 · Недостаточно баланса у провайдера";
            case 429:return "429 · Лимит запросов или токенов. Повтори позже";
            default:return status>=500?"HTTP "+status+" · Ошибка сервера":"HTTP "+status+" · Запрос отклонён";
        }
    }
}
