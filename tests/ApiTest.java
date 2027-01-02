package dev.foldcruft.slate;
public class ApiTest{
 public static void main(String[] args){
  if(!ApiEndpoint.base("https://example.org/api/v1/chat/completions/").equals("https://example.org/api/v1"))throw new AssertionError();
  for(String raw:new String[]{"http://example.org","https://example.org/login#k=x","https://a@b.org/v1","https://example.org/v1?key=x","https://example.org/login"}){
   try{ApiEndpoint.base(raw);throw new AssertionError(raw);}catch(IllegalArgumentException expected){}
  }
  if(!ApiEndpoint.formatHint(400,"invalid_request_error","messages","system role is unsupported").equals("compact"))throw new AssertionError("format");
  if(!ApiEndpoint.formatHint(400,"","max_tokens","required parameter").equals("max_tokens"))throw new AssertionError("tokens");
  if(!ApiEndpoint.formatHint(422,"","","").equals("compact"))throw new AssertionError("empty error");
  if(!ApiEndpoint.formatHint(400,"content_filter","messages","blocked by safety policy").isEmpty())throw new AssertionError("policy");
  if(!ApiEndpoint.formatHint(400,"model_not_found","model","unknown model").isEmpty())throw new AssertionError("model");
  if(!ApiEndpoint.formatHint(401,"invalid_request_error","messages","invalid format").isEmpty())throw new AssertionError("auth");
  if(!ApiEndpoint.formatHint(429,"invalid_request_error","messages","invalid format").isEmpty())throw new AssertionError("rate");
  if(ApiEndpoint.profileSlot("p-alpha123","https://example.org/v1").equals(ApiEndpoint.profileSlot("p-beta456","https://example.org/v1")))throw new AssertionError("profile isolation");
  if(ApiEndpoint.embeddedStatus("insufficient_balance",0)!=402)throw new AssertionError("embedded billing");
  if(!ApiEndpoint.formatHint(402,"insufficient_balance","messages","invalid format").isEmpty())throw new AssertionError("billing retry");
  if(!ApiEndpoint.formatHint(400,"invalid_parameter","max_tokens","unsupported parameter; use max_completion_tokens").equals("max_completion_tokens"))throw new AssertionError("limit field");
  if(!ApiEndpoint.formatHint(400,"invalid_parameter","max_completion_tokens","unknown field").equals("omit_tokens"))throw new AssertionError("omit limit");
  if(!ApiEndpoint.formatHint(400,"invalid_parameter","max_tokens","must be at most 4096").equals("smaller_tokens"))throw new AssertionError("reduce limit");
  String sanitized=ApiEndpoint.safeDiagnostic("Key test-canary-value Bearer other-secret-value; api_key=synthetic-example; https://example.test/a?token=private-value","test-canary-value");
  if(sanitized.contains("test-canary-value")||sanitized.contains("other-secret-value")||sanitized.contains("synthetic-example")||sanitized.contains("private-value"))throw new AssertionError("secret not redacted");
  if(!ApiEndpoint.safeDiagnostic("{\"messages\":[{\"content\":\"project-canary\"}]}", "").contains("скрыты"))throw new AssertionError("request body");
  System.out.println("PASS: URL validation, compatibility classification and diagnostic redaction");
 }
}
