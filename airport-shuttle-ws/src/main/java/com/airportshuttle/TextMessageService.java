package com.airportshuttle;

import java.util.Base64;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@Service
public class TextMessageService {
	private final RestClient client=RestClient.builder().baseUrl("https://api.twilio.com").build();
	@Value("${shuttle.sms.account-sid:}") private String accountSid;
	@Value("${shuttle.sms.auth-token:}") private String authToken;
	@Value("${shuttle.sms.from:}") private String from;
	@Value("${shuttle.sms.enabled:false}") private boolean enabled;

	public boolean configured(){return enabled&&!accountSid.isBlank()&&!authToken.isBlank()&&!from.isBlank();}
	public void send(String phone,String text){
		if(!configured()||phone==null||phone.isBlank())return;
		MultiValueMap<String,String> body=new LinkedMultiValueMap<>();body.add("To",phone);body.add("From",from);body.add("Body",text);
		String credentials=Base64.getEncoder().encodeToString((accountSid+":"+authToken).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		try{client.post().uri("/2010-04-01/Accounts/{sid}/Messages.json",accountSid).header("Authorization","Basic "+credentials).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(body).retrieve().toBodilessEntity();}catch(Exception ignored){/* Provider outages must never block ride-state changes. */}
	}
}
