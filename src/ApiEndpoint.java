package dev.foldcruft.slate;
import java.net.URI;
import java.util.Locale;

/** Explicit HTTPS API base and bounded, credential-safe error diagnostics. */
final class ApiEndpoint {
    static String base(String raw) {
        try {
            URI uri=new URI(raw.trim());
            if(!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null ||
                uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null ||
                !uri.getRawPath().matches("(/[A-Za-z0-9._~-]+)*/?") ||
                uri.getRawPath().contains("..")) throw new Exception();
            String host=uri.getHost().toLowerCase(Locale.ROOT);
            if(host.equals("generativelanguage.googleapis.com")||host.equals("aistudio.google.com")||host.equals("openrouter.ai"))
                throw new IllegalArgumentException("Этот API имеет возрастные ограничения 18+.");
            String path=uri.getRawPath().replaceAll("/+$","");
            path=path.replaceFirst("/(?:chat/completions|models)$","");
            if(path.equals("/login")||path.equals("/chat"))throw new Exception();
            return "https://"+uri.getRawAuthority()+path;
        }catch(IllegalArgumentException e){throw e;}catch(Exception e){throw new IllegalArgumentException("Нужен HTTPS Base URL без ключа, параметров или ссылки входа");}
    }
    static String profileSlot(String profile,String rawBase){
        if(profile==null||!profile.matches("p-[a-z0-9-]{5,80}"))
            throw new IllegalArgumentException("Некорректный ID подключения");
        return "profile:"+profile+"|"+base(rawBase);
    }
    static int embeddedStatus(String code,int status){
        String lower=code==null?"":code.toLowerCase(Locale.ROOT);
        if(lower.matches(".*(insufficient.balance|insufficient.credit|payment.required|billing.hard.limit).*"))return 402;
        return status;
    }
    static String error(int status){
        switch(status){
            case 400:return "400 · Сервер отклонил запрос";
            case 422:return "422 · Сервер не принял формат запроса";
            case 401:return "401 · Ключ не принят. Проверь его и адрес сервера";
            case 403:return "403 · Нет доступа к модели или сервису";
            case 404:return "404 · Проверь Base URL и ID модели";
            case 402:return "402 · Недостаточно баланса у провайдера";
            case 408:return "408 · Сервер не дождался запроса";
            case 413:return "413 · Запрос слишком большой";
            case 429:return "429 · Лимит запросов или токенов. Повтори позже";
            case 0:return "API вернул ошибку вместо ответа";
            default:return status>=500?"HTTP "+status+" · Ошибка сервера":"HTTP "+status+" · Запрос отклонён";
        }
    }
    /** Retry only a known request-schema error. Never retry auth, quota, model access or policy errors. */
    static String formatHint(int status,String code,String param,String message){
        if(status!=400 && status!=422 && status!=413)return "";
        if("model".equalsIgnoreCase(param==null?"":param.trim()))return "";
        String all=(code+" "+param+" "+message).toLowerCase(Locale.ROOT);
        if(all.matches("(?s).*(policy|moderation|content.filter|content_filter|safety|unsafe|violation|inappropriat|sensitive.content|content.reject|guardrail|content.not.allowed|blocked|prohibit|disallowed|abuse|jailbreak|harmful|refus|forbidden|permission|not.authorized|unauthorized|authentication|api.key|invalid.key|quota|balance|credit|billing|rate.limit|model.not.found|model_not_found|unknown.model|invalid.model|model.not.supported|not.available|restricted|модерац|цензур|запрещ|политик|безопасност|баланс|оплат|доступ|ключ).*"))return "";
        // A gateway can require a different output-limit field or reject a requested maximum.
        boolean tokenField=all.contains("max_tokens")||all.contains("max_completion_tokens");
        if(tokenField && all.matches("(?s).*(too.high|too.large|at.most|less.than|greater.than|must.be.between|out.of.range|maximum.allowed|exceeds|maximum.value|must.be.at.most|less.than.or.equal|limit.*exceed).*"))
            return "smaller_tokens";
        if(tokenField && all.matches("(?s).*(unsupported|not.supported|unknown|unrecognized|unexpected|not.allowed|extra.forbidden|extra.inputs|not.permitted).*")){
            if(all.contains("max_tokens") && all.contains("max_completion_tokens"))return "max_completion_tokens";
            return all.contains("max_completion_tokens")?"omit_tokens":"max_completion_tokens";
        }
        // A missing token limit is unusual but supported without guessing the model ID.
        if(all.matches("(?s).*(required|missing|must.provide|must.be.specified|обязател|не.указан|необходим).*")){
            if(all.contains("max_completion_tokens"))return "max_completion_tokens";
            if(all.contains("max_tokens"))return "max_tokens";
        }
        if(status==413 || all.matches("(?s).*(context.length|context_length|too.long|too.large|token.limit|maximum.context|maximum.*tokens|request.size|messages|message.role|system.role|system.message|system.prompt|unsupported.role|schema|json|invalid.request|validation|invalid.parameter|invalid.argument|malformed|bad.request|формат|сообщени|слишком.больш|контекст).*"))return "compact";
        // An empty/generic HTTP 400 with no explanation can be a gateway schema mismatch.
        if((code==null||code.trim().isEmpty()) && (param==null||param.trim().isEmpty()) && (message==null||message.trim().isEmpty()))return "compact";
        if(all.trim().matches("(400|422|bad_request|bad request|invalid_request_error|invalid_request|invalid request)"))return "compact";
        return "";
    }
    /** Do not expose a credential, raw request, huge error, or arbitrary server HTML. */
    static String safeDiagnostic(String value,String secret){
        if(value==null)return "";
        String v=value;
        if(secret!=null&&!secret.isEmpty())v=v.replace(secret,"[ключ]");
        v=v.replaceAll("(?i)\\bBearer\\s+[^\\s,;\"']+","Bearer [ключ]")
            .replaceAll("(?i)\\b(?:sk|rk|pk|sess)-[A-Za-z0-9_\\-]{8,}","[ключ]")
            .replaceAll("(?i)(api[_ -]?key|authorization|access[_ -]?token|password|secret|token)([\"']?\\s*[:=]\\s*[\"']?)[^\\s,;&\"'}]+","$1$2[скрыто]")
            .replaceAll("(?i)https?://[^\\s\"'<>]+[?#][^\\s\"'<>]*","[URL скрыт]");
        String low=v.toLowerCase(Locale.ROOT);
        if(low.contains("<html")||low.contains("<!doctype")||low.contains("```")||
             low.matches("(?s).*\\\"(?:messages|content|files|authorization|api_key)\\\"\\s*:.*"))
            return "Подробности содержат тело запроса или HTML и скрыты.";
        v=v.replaceAll("[\\p{Cntrl}\\s]+"," ").trim();
        return v.length()>400?v.substring(0,400)+"…":v;
    }
}
