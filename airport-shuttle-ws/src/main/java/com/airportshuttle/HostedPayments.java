package com.airportshuttle;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import static com.airportshuttle.Auth.error;

/** Only the provider's checkout page handles wallet authorization. */
@Component
class HostedPayments {
    record Session(String token,String url){}
    enum Result { PAID, PENDING, FAILED, REVIEW }
    private final Environment env;
    private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    HostedPayments(Environment env,ObjectMapper json){this.env=env;this.json=json;}
    private String value(String key){return env.getProperty(key,"").trim();}
    private static final String WAVE="https://api.wave.com/v1/checkout/sessions";
    private static final String PD="https://app.paydunya.com/api/v1/checkout-invoice/";
    List<String> methods(){
        List<String> available=new ArrayList<>();
        if(!value("app.public-url.passenger").startsWith("https://"))return available;
        if(!value("PAYDUNYA_MASTER_KEY").isBlank()&&!value("PAYDUNYA_PRIVATE_KEY").isBlank()&&!value("PAYDUNYA_TOKEN").isBlank()){
            if(!value("PAYDUNYA_ORANGE_MALI_CHANNEL").isEmpty())available.add("ORANGE_MONEY");
            if(!value("PAYDUNYA_MOOV_MALI_CHANNEL").isEmpty())available.add("MOOV_MONEY");
        }
        if(!value("WAVE_API_KEY").isBlank())available.add("WAVE");
        return available;
    }

    private JsonNode exchange(String url,Object body){
        try{
            var req=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
                .header("Content-Type","application/json").header("Accept","application/json");
            if(url.startsWith(WAVE))req.header("Authorization","Bearer "+value("WAVE_API_KEY"));
            else req.header("PAYDUNYA-MASTER-KEY",value("PAYDUNYA_MASTER_KEY"))
                .header("PAYDUNYA-PRIVATE-KEY",value("PAYDUNYA_PRIVATE_KEY"))
                .header("PAYDUNYA-TOKEN",value("PAYDUNYA_TOKEN"));
            if(body!=null)req.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            var res=http.send(req.build(),HttpResponse.BodyHandlers.ofString());
            if(res.statusCode()/100==2)return json.readTree(res.body());
        }catch(InterruptedException ex){Thread.currentThread().interrupt();}
        catch(java.io.IOException ignored){}
        throw error(503,"Payment service unavailable. Check your payment status before trying again.");
    }

    Session create(String method,String id,long total){
        if(!methods().contains(method))throw error(409,"This payment method is unavailable.");
        String back=value("app.public-url.passenger").replaceFirst("/?$","/")+"?checkout="+id;
        boolean wave=method.equals("WAVE");
        JsonNode res;
        if(wave)res=exchange(WAVE,Map.of("amount",Long.toString(total),"currency","XOF","client_reference",id,
                "success_url",back,"error_url",back+"&cancelled=1"));
        else{
            String channel=value(method.equals("ORANGE_MONEY")?"PAYDUNYA_ORANGE_MALI_CHANNEL":"PAYDUNYA_MOOV_MALI_CHANNEL");
            res=exchange(PD+"create",Map.of("invoice",Map.of("total_amount",total,"description","Airport Shuttle"),
                "store",Map.of("name","Airport Shuttle"),"custom_data",Map.of("checkout_id",id),"channels",List.of(channel),
                "actions",Map.of("return_url",back,"cancel_url",back+"&cancelled=1")));
            if(!"00".equals(res.path("response_code").asText()))throw error(502,"Checkout could not be created.");
        }
        String url=res.path(wave?"wave_launch_url":"response_text").asText();
        String token=res.path(wave?"id":"token").asText();
        if(!token.matches("[a-zA-Z0-9_-]{1,160}")||!url.startsWith(wave?"https://pay.wave.com/":"https://app.paydunya.com/checkout/"))
            throw error(502,"Invalid checkout session.");
        return new Session(token,url);
    }

    Result verify(String method,String id,String token,long total){
        if(!methods().contains(method))return Result.PENDING;
        boolean wave=method.equals("WAVE");
        JsonNode res=exchange((wave?WAVE+"/":PD+"confirm/")+token,null);
        return check(res,wave,id,token,total);
    }
    Result check(JsonNode res,boolean wave,String id,String token,long total){
        if(wave){
            if(!token.equals(res.path("id").asText())||!id.equals(res.path("client_reference").asText()))return Result.REVIEW;
            if("expired".equals(res.path("checkout_status").asText()))return Result.FAILED;
            if(!"complete".equals(res.path("checkout_status").asText())||!"succeeded".equals(res.path("payment_status").asText()))return Result.PENDING;
            return "XOF".equals(res.path("currency").asText()) && Long.toString(total).equals(res.path("amount").asText())
                ?Result.PAID:Result.REVIEW;
        }
        if(!"00".equals(res.path("response_code").asText()))return Result.PENDING;
        try{
            byte[] expected=MessageDigest.getInstance("SHA-512").digest(value("PAYDUNYA_MASTER_KEY").getBytes(StandardCharsets.UTF_8));
            if(!MessageDigest.isEqual(expected,HexFormat.of().parseHex(res.path("hash").asText())))return Result.REVIEW;
        }catch(IllegalArgumentException|NoSuchAlgorithmException ex){return Result.REVIEW;}
        String status=res.path("status").asText();
        if(Set.of("cancelled","canceled","failed").contains(status))return Result.FAILED;
        if(!"completed".equals(status))return Result.PENDING;
        return "live".equals(res.path("mode").asText()) && id.equals(res.path("custom_data").path("checkout_id").asText())
            && Long.toString(total).equals(res.path("invoice").path("total_amount").asText())
            && "XOF".equals(res.path("invoice").path("currency").asText(res.path("currency").asText("XOF")))
            ?Result.PAID:Result.REVIEW;
    }
}
