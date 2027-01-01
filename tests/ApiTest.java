package dev.foldcruft.slate;
public class ApiTest{
 public static void main(String[] args){
  if(!ApiEndpoint.base("https://example.org/api/v1/chat/completions/").equals("https://example.org/api/v1"))throw new AssertionError();
  for(String raw:new String[]{"http://example.org","https://example.org/login#k=x","https://a@b.org/v1","https://example.org/v1?key=x","https://example.org/login"}){
   try{ApiEndpoint.base(raw);throw new AssertionError(raw);}catch(IllegalArgumentException expected){}
  }
  System.out.println("PASS: URL validation and no credential URL");
 }
}
