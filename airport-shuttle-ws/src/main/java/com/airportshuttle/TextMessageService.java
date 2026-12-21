package com.airportshuttle;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClientResponseException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@Service
public class TextMessageService {
	private final JdbcTemplate db;
	private final RestClient client;
	public TextMessageService(JdbcTemplate db) {
		this.db=db;
		var transport=new SimpleClientHttpRequestFactory();
		transport.setConnectTimeout(3000);
		transport.setReadTimeout(5000);
		client=RestClient.builder().baseUrl("https://api.twilio.com").requestFactory(transport).build();
	}
	@Value("${shuttle.sms.account-sid:}") private String accountSid;
	@Value("${shuttle.sms.auth-token:}") private String authToken;
	@Value("${shuttle.sms.from:}") private String from;
	@Value("${shuttle.sms.enabled:false}") private boolean enabled;

	public boolean configured(){return enabled&&!accountSid.isBlank()&&!authToken.isBlank()&&!from.isBlank();}
	public void enqueue(long tripId,String phone,String message) {
		if(configured() && phone!=null && !phone.isBlank())
			db.update("INSERT INTO sms_outbox(trip_id,phone,message) VALUES(?,?,?)",tripId,phone,message);
	}

    @Value("${TWILIO_WHATSAPP_FROM:}") private String whatsappFrom;
    @Value("${TWILIO_WHATSAPP_SAFETY_TEMPLATE:}") private String template;
    @Value("${WHATSAPP_ENABLED:false}") private boolean whatsappEnabled;

    boolean whatsappConfigured(){
        return whatsappEnabled&&!accountSid.isBlank()&&!authToken.isBlank()&&!whatsappFrom.isBlank()&&!template.isBlank();
    }
    void enqueueSafety(long trip,long link,Long incident,String phone,boolean whatsapp,String title,
                       String name,String vehicle,String location,String url){
        String sql="INSERT INTO sms_outbox(trip_id,safety_link,incident_id,phone,channel,message) VALUES(?,?,?,?,?,?)";
        if(configured())db.update(sql,trip,link,incident,phone,"SMS",
            "Airport Shuttle · "+title+" · "+name+" · "+vehicle+" · "+location+" · "+url);
        if(whatsapp && whatsappConfigured()){
            var fields=Map.of("1",title,"2",name,"3",vehicle.strip(),"4",location,"5",url);
            db.update(sql,trip,link,incident,phone,"WHATSAPP",new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(fields).toString());
        }
    }

	@Scheduled(fixedDelay=3000)
	public void deliver() {
		if(!configured()&&!whatsappConfigured())return;
        db.update("""
            UPDATE sms_outbox s JOIN ride_links l ON l.id=s.safety_link
            SET s.status='CANCELLED',s.message='[revoked]' WHERE s.status='PENDING'
              AND (l.revoked_at IS NOT NULL OR l.expires_at<=NOW())
            """);
        db.update("UPDATE sms_outbox SET message='[redacted]' WHERE safety_link IS NOT NULL AND status IN ('ACCEPTED','FAILED','UNKNOWN') AND message<>'[redacted]'");
		// A lost response may mean the provider accepted the message. Flag it for review.
		db.update("UPDATE sms_outbox SET status='UNKNOWN' WHERE status='SENDING' AND available_at<NOW()");
		for(var row:db.queryForList("SELECT id,phone,message,attempts,channel FROM sms_outbox WHERE status='PENDING' AND available_at<=NOW() AND ((channel='SMS' AND ?) OR (channel='WHATSAPP' AND ?)) ORDER BY incident_id IS NOT NULL DESC,id LIMIT 10",configured(),whatsappConfigured())) {
			Object id=row.get("id");
			if(db.update("UPDATE sms_outbox SET status='SENDING',attempts=attempts+1,available_at=DATE_ADD(NOW(), INTERVAL 2 MINUTE) WHERE id=? AND status='PENDING' AND available_at<=NOW()",id)!=1)continue;
			var body=new LinkedMultiValueMap<String,String>();
			if("WHATSAPP".equals(row.get("channel"))){
                body.add("To","whatsapp:"+row.get("phone"));body.add("From","whatsapp:"+whatsappFrom);
                body.add("ContentSid",template);body.add("ContentVariables",row.get("message").toString());
            }else{
                body.add("To",row.get("phone").toString());body.add("From",from);body.add("Body",row.get("message").toString());
            }
			try {
				var result=client.post().uri("/2010-04-01/Accounts/{sid}/Messages.json",accountSid)
					.headers(h->h.setBasicAuth(accountSid,authToken)).contentType(MediaType.APPLICATION_FORM_URLENCODED)
					.body(body).retrieve().body(com.fasterxml.jackson.databind.JsonNode.class);
				String ref=result==null?"":result.path("sid").asText();
				db.update("UPDATE sms_outbox SET status=?,provider_ref=? WHERE id=?",ref.isBlank()?"UNKNOWN":"ACCEPTED",ref,id);
			} catch(RestClientResponseException e) {
				int code=e.getStatusCode().value();
				boolean retry=code==429 && ((Number)row.get("attempts")).intValue()<4;
				db.update("UPDATE sms_outbox SET status=?,available_at=DATE_ADD(NOW(),INTERVAL 1 MINUTE) WHERE id=?",retry?"PENDING":code>=500?"UNKNOWN":"FAILED",id);
			} catch(org.springframework.web.client.RestClientException e) {
				db.update("UPDATE sms_outbox SET status='UNKNOWN' WHERE id=?",id);
			}
		}
	}
}
