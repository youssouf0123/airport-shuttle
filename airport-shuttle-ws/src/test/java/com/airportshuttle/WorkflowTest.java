package com.airportshuttle;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:mysql://127.0.0.1:${TEST_DB_PORT:3306}/airport_shuttle_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
		"shuttle.seed-demo=true", "app.email.enabled=false", "shuttle.sms.enabled=false" })
@AutoConfigureMockMvc
@Transactional
class WorkflowTest {
    @org.springframework.test.context.bean.override.mockito.MockitoBean HostedPayments gateway;
	@Autowired
	MockMvc mvc;
	@Autowired
	ObjectMapper json;
	@Autowired
	JdbcTemplate db;
	@Value("${shuttle.demo-password}")
	String password;
	Cookie passenger, dispatch, driver, driver2;
	long driverId;

	@BeforeEach
	void sessions() throws Exception {
		for (String table : List.of("push_deliveries", "push_subscriptions", "notifications", "trip_events", "trips"))
			db.update("DELETE FROM " + table);
		db.update("UPDATE users SET location_enabled=true,map_at=NOW(),map_lat=12.1,map_lng=-8.1,duty='ONLINE',duty_seen=NOW() WHERE role='DRIVER'");
		passenger = login("passenger");
		dispatch = login("dispatch");
		driver = login("driver");
		driver2 = login("driver2");
		driverId = call("GET", "/api/auth/me", driver, null, 200).get("id").asLong();
	}

	Cookie login(String name) throws Exception {
		return sessionCookie(mvc
				.perform(post("/api/auth/login").header("X-Shuttle-Request", "1").contentType("application/json")
						.content(json
								.writeValueAsString(Map.of("email", name + "@shuttle.local", "password", password))))
				.andExpect(status().isOk()).andReturn());
	}

	Cookie sessionCookie(MvcResult result) {
		String header = result.getResponse().getHeader("Set-Cookie");
		var parsed = java.net.HttpCookie.parse(header).get(0);
		return new Cookie(parsed.getName(), parsed.getValue());
	}

	JsonNode call(String method, String path, Cookie session, Object body, int expected) throws Exception {
		var request = switch (method) {
		case "POST" -> post(path);
		case "PUT" -> put(path);
		case "DELETE" -> delete(path);
		default -> get(path);
		};
		request.cookie(session).header("X-Shuttle-Request", "1");
		if (body != null)
			request.contentType("application/json").content(json.writeValueAsString(body));
		var response = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();
		String text = response.getContentAsString();
		return text.isEmpty() ? json.nullNode() : json.readTree(text);
	}

	Map<String, Object> booking() {
		return new HashMap<>(Map.of("paymentMethod","CASH","pickupId", 4, "destinationId", 1, "flight", "DL 204", "pickupAt",
				Instant.now().plusSeconds(3600).toString(), "passengers", 2, "bags", 2, "notes", "Two blue suitcases",
				"requestKey", UUID.randomUUID().toString()));
	}

	@Test
	void immediatePickupUsesServerTimeAndReplaysSafely() throws Exception {
		var b = booking();
		b.remove("pickupAt");
		call("POST", "/api/trips", passenger, b, 400);
		b.put("pickupNow", true);
		Instant before = Instant.now().minusSeconds(1);
		var trip = call("POST", "/api/trips", passenger, b, 200);
		assertThat(Instant.parse(trip.get("pickupAt").asText())).isBetween(before, Instant.now().plusSeconds(1));
		assertThat(call("POST", "/api/trips", passenger, b, 200).get("id")).isEqualTo(trip.get("id"));
		b.put("pickupAt", Instant.now().plusSeconds(3600).toString());
		call("POST", "/api/trips", passenger, b, 400);
	}

    @Autowired AutoDispatch automation;

    @Test
    void automaticAssignmentUsesNearestAndSkipsDeclines() throws Exception {
        long other=call("GET","/api/auth/me",driver2,null,200).get("id").asLong();
        db.update("UPDATE users u JOIN locations l ON l.id=4 SET u.map_lat=l.lat,u.map_lng=l.lng WHERE u.id=?",driverId);
        long id=book().get("id").asLong();
        String path="/api/trips/"+id;
        String setting="/api/trips/auto-assign";
        call("PUT",setting,passenger,Map.of("enabled",true),403);
        call("PUT",setting,driver,Map.of("enabled",true),403);
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").isNull()).isTrue();
        call("PUT",setting,dispatch,Map.of("enabled",true),200);
        automation.sweep();
        automation.sweep();
        var assigned=call("GET",path,dispatch,null,200);
        assertThat(assigned.get("driverId").asLong()).isEqualTo(driverId);
        assertThat(assigned.get("version").asInt()).isEqualTo(1);
        var queue=call("GET","/api/trips/queue",dispatch,null,200);
        assertThat(queue.get("autoAssign").asBoolean()).isTrue();
        assertThat(queue.get("assignmentNotices").get(0).get("tripId").asLong()).isEqualTo(id);
        assertThat(call("GET",path+"/events",dispatch,null,200).toString()).contains("Auto-dispatch");
        call("PUT",setting,dispatch,Map.of("enabled",false),200);
        state(assigned,"REQUESTED");
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").asLong()).isEqualTo(other);
    }

    @Test
    void routeEditDoesNotTriggerEarlyDispatch() throws Exception {
        long id=book().get("id").asLong();
        String path="/api/trips/"+id;
        call("PUT",path+"/route",dispatch,Map.of("pickupId",5,"destinationId",2,"notes","New pickup","version",0),200);
        db.update("UPDATE trips SET created_at=NOW()-INTERVAL 4 MINUTE WHERE id=?",id);
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").isNull()).isTrue();
    }

    @Test
    void delayedDispatchRetriesWithFreshGpsAndRespectsConflicts() throws Exception {
        long id=book().get("id").asLong();
        String path="/api/trips/"+id;
        db.update("UPDATE trips SET created_at=NOW()-INTERVAL 5 MINUTE WHERE id=?",id);
        db.update("UPDATE users SET map_at=NOW()-INTERVAL 3 MINUTE WHERE role='DRIVER'");
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").isNull()).isTrue();
        db.update("UPDATE users SET map_at=NOW() WHERE id=?",driverId);
        var manual=assign(book());
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").isNull()).isTrue();
        state(manual,"REQUESTED");
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).get("driverId").asLong()).isEqualTo(driverId);
    }

    private void expireOffers(){
        db.update("UPDATE trips SET offer_until=NOW()-INTERVAL 1 SECOND WHERE status='ASSIGNED'");
        automation.rotate();
    }

    @Test
    void rotatesUntilAcceptedAndEscalatesOnce() throws Exception {
        long other=call("GET","/api/auth/me",driver2,null,200).path("id").asLong();
        var trip=assign(book());
        String path="/api/trips/"+trip.get("id");
        assertThat(Instant.parse(trip.path("offerUntil").asText())).isBetween(Instant.now().plusSeconds(55),Instant.now().plusSeconds(61));
        automation.rotate();
        assertThat(call("GET",path,dispatch,null,200).path("driverId").asLong()).isEqualTo(driverId);
        for(long expected:List.of(other,driverId,other)){
            expireOffers();
            assertThat(call("GET",path,dispatch,null,200).path("driverId").asLong()).isEqualTo(expected);
        }
        var queue=call("GET","/api/trips/queue?status=attention",dispatch,null,200);
        assertThat(queue.path("assignmentNotices").get(0).path("escalation").asInt()).isOne();
        assertThat(queue.path("content").get(0).path("offerFailures").asInt()).isEqualTo(3);
        call("PUT",path+"/status",driver,Map.of("status","ACCEPTED","version",1),404);
        var accepted=call("PUT",path+"/status",driver2,Map.of("status","ACCEPTED","version",4),200);
        assertThat(accepted.path("offerUntil").isNull()).isTrue();
        expireOffers();
        assertThat(call("GET",path,dispatch,null,200).path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(call("GET",path+"/events",dispatch,null,200).toString()).contains("OFFER_TIMEOUT");
    }

    @Test
    void soleDriverKeepsOfferAndUnavailableReturnsToQueue() throws Exception {
        db.update("UPDATE users SET duty='OFFLINE' WHERE role='DRIVER' AND id<>?",driverId);
        var trip=assign(book());
        String path="/api/trips/"+trip.get("id");
        expireOffers();
        automation.rotate();
        var waiting=call("GET",path,dispatch,null,200);
        assertThat(waiting.path("driverId").asLong()).isEqualTo(driverId);
        assertThat(waiting.path("version").asInt()).isOne();
        assertThat(waiting.path("offerFailures").asInt()).isOne();
        db.update("UPDATE users SET duty='OFFLINE' WHERE id=?",driverId);
        automation.rotate();
        assertThat(call("GET",path,dispatch,null,200).path("status").asText()).isEqualTo("REQUESTED");
        db.update("UPDATE users SET duty='ONLINE' WHERE role='DRIVER' AND id<>?",driverId);
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).path("status").asText()).isEqualTo("ASSIGNED");
    }

    @Test
    void lateAcceptCannotBeatRotation() throws Exception {
        var trip=assign(book());
        db.update("UPDATE trips SET offer_until=NOW()-INTERVAL 1 SECOND");
        call("PUT","/api/trips/"+trip.get("id")+"/status",driver,Map.of("status","ACCEPTED","version",1),404);
    }

    @Test
    void sharedRotationPreservesItineraryAndAcceptedRiders() throws Exception {
        var b=booking();
        b.put("rideType","SHARED");
        long first=call("POST","/api/trips",passenger,b,200).path("id").asLong();
        b.put("requestKey",UUID.randomUUID().toString());
        long second=call("POST","/api/trips",passenger,b,200).path("id").asLong();
        call("POST","/api/shared-rides",dispatch,Map.of("driverId",driverId,"tripIds",List.of(first,second)),200);
        expireOffers();
        assertThat(call("GET","/api/trips/"+first+"/shared-itinerary",driver2,null,200).size()).isEqualTo(4);
        call("PUT","/api/trips/"+first+"/status",driver2,Map.of("status","ACCEPTED","version",2),200);
        expireOffers();
        assertThat(call("GET","/api/trips/"+first,driver2,null,200).path("status").asText()).isEqualTo("ACCEPTED");
        assertThat(call("GET","/api/trips/"+second,driver,null,200).path("sharedGroupId").isNull()).isTrue();
    }

    @Test
    void rideSharingIsScopedRevocableAndExpires() throws Exception {
        var offer=assign(book());
        String path="/api/safety/rides/"+offer.get("id")+"/link";
        call("POST",path,passenger,null,404);
        var accepted=state(offer,"ACCEPTED");
        call("POST",path,driver2,null,404);
        call("POST",path,dispatch,null,403);
        var url=call("POST",path,passenger,null,200).get("url").asText();
        var token=Map.of("token",url.split("#track=")[1]);
        var snapshot=call("POST","/api/safety/track",driver2,token,200);
        assertThat(snapshot.path("driver").asText()).isEqualTo(accepted.path("driverName").asText());
        assertThat(snapshot.path("lat").asDouble()).isEqualTo(12.1);
        assertThat(snapshot.toString()).doesNotContain("passengerId","phone","notes","email","fare");
        call("DELETE",path,passenger,null,200);
        call("POST","/api/safety/track",driver2,token,404);
        var next=call("POST",path,passenger,null,200).get("url").asText();
        state(accepted,"REQUESTED");
        call("POST","/api/safety/track",passenger,Map.of("token",next.split("#track=")[1]),404);
    }

    @Test
    void emergencyContactsAndIncidentsStaySeparate() throws Exception {
        var contact=Map.of("name","Test","phone","+22370000000","relationship","Sibling","whatsapp",false);
        call("PUT","/api/safety/contacts",passenger,Map.of("contacts",List.of(contact),"autoShare",false),200);
        assertThat(call("GET","/api/safety/contacts",driver,null,200).path("contacts").size()).isZero();
        var ride=state(assign(book()),"ACCEPTED");
        String path="/api/safety/rides/"+ride.get("id")+"/sos";
        var request=Map.of("requestId",UUID.randomUUID());
        call("POST",path,driver2,request,404);
        var alert=call("POST",path,passenger,request,200);
        assertThat(alert.path("messages").size()).isZero();
        assertThat(alert.path("contacts").asInt()).isOne();
        call("POST",path,passenger,request,200);
        call("POST",path,driver,Map.of("requestId",UUID.randomUUID()),200);
        String incidents="/api/safety/incidents";
        call("GET",incidents,passenger,null,403);
        var list=call("GET",incidents,dispatch,null,200);
        assertThat(list.size()).isEqualTo(2);
        assertThat(list.get(0).path("liveLat").asDouble()).isEqualTo(12.1);
        String event=incidents+"/"+alert.path("incident").path("id");
        call("PUT",event+"/resolve",dispatch,null,409);
        call("PUT",event+"/acknowledge",dispatch,null,200);
        call("PUT",event+"/resolve",dispatch,null,200);
        assertThat(call("GET",incidents,dispatch,null,200).size()).isOne();
    }

    @Autowired TripUpdates updates;

    @Test
    void consentQueuesAutomaticSharingAndSosWithoutContactingAProvider() throws Exception {
        // This queue writer is not a scheduled bean. Fixture rows roll back with the test.
        var outbox=new TextMessageService(db){
            @Override public boolean configured(){return true;}
            @Override boolean whatsappConfigured(){return true;}
        };
        var service=new RideSafety(db,outbox,updates,"https://passenger.example.invalid");
        var trip=state(assign(book()),"ACCEPTED");
        long id=trip.path("id").asLong();
        long owner=trip.path("passengerId").asLong();
        var req=new org.springframework.mock.web.MockHttpServletRequest();
        req.getSession().setAttribute("user",new Auth.User(owner,"Rider","","","PASSENGER","",0,0,null));
        var contacts=List.of(new RideSafety.Contact("Sibling","+22370000000","Family",true),
                             new RideSafety.Contact("Friend","+22370000001","Friend",false));
        service.save(req,new RideSafety.Preferences(contacts,true));
        service.accepted(id);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sms_outbox WHERE trip_id=? AND safety_link IS NOT NULL AND incident_id IS NULL",Integer.class,id)).isEqualTo(3);
        var input=new RideSafety.Emergency(UUID.randomUUID());
        service.alert(id,input,req);
        service.alert(id,input,req);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM sms_outbox WHERE trip_id=? AND incident_id IS NOT NULL",Integer.class,id)).isEqualTo(3);
        var message=db.queryForObject("SELECT message FROM sms_outbox WHERE trip_id=? AND incident_id IS NOT NULL AND channel='WHATSAPP'",String.class,id);
        assertThat(message).contains("SOS","https://passenger.example.invalid/#track=","12.1");
        service.save(req,new RideSafety.Preferences(List.of(),false));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ride_links WHERE trip_id=? AND revoked_at IS NULL",Integer.class,id)).isZero();
    }

	@Test
	void onlyDispatchCanReadMetrics() throws Exception {
		call("GET", "/api/operations/metrics", passenger, null, 403);
		call("GET", "/api/operations/metrics", driver, null, 403);
		var metrics = call("GET", "/api/operations/metrics", dispatch, null, 200);
		assertThat(metrics.get("poolLimit").asInt()).isPositive();
		assertThat(metrics.has("serverErrors")).isTrue();
	}

	@Test
	void passengerLiveCombinesOnlyTheCurrentPassengersData() throws Exception {
		book();
		var live = call("GET", "/api/trips/passenger-live", passenger, null, 200);
		assertThat(live.get("trips")).isEqualTo(call("GET", "/api/trips", passenger, null, 200));
		assertThat(live.get("notices")).isEqualTo(call("GET", "/api/notifications", passenger, null, 200));
		call("GET", "/api/trips/passenger-live", driver, null, 403);
		call("GET", "/api/trips/passenger-live", dispatch, null, 403);
	}

	@Test
	void staleTabCannotUseAnotherAccountsSession() throws Exception {
		mvc.perform(get("/api/trips").cookie(passenger).header("X-Shuttle-Account", String.valueOf(driverId)))
				.andExpect(status().isUnauthorized());
		call("GET", "/api/trips", passenger, null, 200);
	}

	@Test
	void seriesRetriesKeepTheOriginalGroup() throws Exception {
		var first = booking();
		var second = booking();
		second.put("pickupAt", Instant.now().plusSeconds(86400).toString());
		var payload = Map.of("kind", "RECURRING", "frequency", "DAILY", "bookings", List.of(first, second));
		var saved = call("POST", "/api/trips/series", passenger, payload, 200);
		var count = db.queryForObject("SELECT COUNT(*) FROM trip_series", Long.class);
		var replay = call("POST", "/api/trips/series", passenger, payload, 200);
		assertThat(replay).isEqualTo(saved);
		assertThat(db.queryForObject("SELECT COUNT(*) FROM trip_series", Long.class)).isEqualTo(count);
		assertThat(db.queryForObject("SELECT COUNT(*) FROM trips", Long.class)).isEqualTo(2L);
	}

	@Test
	void repeatedKeyWithinSeriesIsRejected() throws Exception {
		var ride = booking();
		call("POST", "/api/trips/series", passenger,
				Map.of("kind", "ROUND_TRIP", "frequency", "NONE", "bookings", List.of(ride, ride)), 400);
		assertThat(db.queryForObject("SELECT COUNT(*) FROM trips", Long.class)).isZero();
	}

	JsonNode book() throws Exception {
		return call("POST", "/api/trips", passenger, booking(), 200);
	}

	JsonNode assign(JsonNode trip) throws Exception {
		return call("PUT", "/api/trips/" + trip.get("id").asLong() + "/assignment", dispatch,
				Map.of("driverId", driverId, "version", trip.get("version").asInt()), 200);
	}

	JsonNode state(JsonNode trip, String state) throws Exception {
        if("IN_TRANSIT".equals(state)&&trip.path("cashDueXof").asLong()>0)
            trip=call("POST","/api/trips/"+trip.get("id")+"/cash",driver,Map.of("version",trip.get("version").asInt(),
                "amountXof",trip.get("cashDueXof").asLong(),"requestId",UUID.randomUUID()),200);
		return call("PUT", "/api/trips/" + trip.get("id").asLong() + "/status", driver,
				Map.of("status", state, "version", trip.get("version").asInt()), 200);
	}

	@Test
	void fullJourneyPersistsReceiptAndAudit() throws Exception {
		JsonNode t = assign(book());
		long id = t.get("id").asLong();
		for (String s : List.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT", "COMPLETED"))
			t = state(t, s);
		var completed=call("GET", "/api/trips/" + id, passenger, null, 200);
        assertThat(completed.get("status").asText()).isEqualTo("COMPLETED");
        for(String field:List.of("driverLat","driverLng","locationAt","etaMinutes"))
            assertThat(completed.path(field).isNull()).isTrue();
		String receiptPath = "/api/trips/" + id + "/receipt";
		var pdf = mvc.perform(get(receiptPath).cookie(passenger)).andExpect(status().isOk())
				.andExpect(content().string(org.hamcrest.Matchers.containsString("Confirmed payments")))
				.andReturn().getResponse().getContentAsByteArray();
		mvc.perform(get(receiptPath).cookie(dispatch)).andExpect(status().isOk())
				.andExpect(content().contentType("application/pdf")).andExpect(content().bytes(pdf));
		call("GET",receiptPath,driver,null,403);
		assertThat(call("GET", "/api/trips/" + id + "/events", dispatch, null, 200).size()).isEqualTo(9);
	}

	@Test
	void bookingsAreValidatedAndRetriesAreIdempotent() throws Exception {
		var b = booking();
		JsonNode first = call("POST", "/api/trips", passenger, b, 200);
		assertThat(call("POST", "/api/trips", passenger, b, 200).get("id")).isEqualTo(first.get("id"));
		b = booking();
		b.put("passengers", 0);
		call("POST", "/api/trips", passenger, b, 400);
		b = booking();
		b.put("bags", 13);
		call("POST", "/api/trips", passenger, b, 400);
		b = booking();
		b.put("destinationId", 4);
		call("POST", "/api/trips", passenger, b, 400);
		b = booking();
		b.put("pickupAt", Instant.now().minusSeconds(60).toString());
		call("POST", "/api/trips", passenger, b, 400);
	}

	@Test
	void authenticationAndRolesAreEnforced() throws Exception {
		mvc.perform(get("/api/trips")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/trips").cookie(passenger).contentType("application/json")
				.content(json.writeValueAsString(booking()))).andExpect(status().isForbidden());
		call("POST", "/api/trips", driver, booking(), 403);
		JsonNode t = book();
		long id = t.get("id").asLong();
		call("PUT", "/api/trips/" + id + "/assignment", passenger, Map.of("driverId", driverId, "version", 0), 403);
		call("GET", "/api/trips/" + id, driver2, null, 404);
		call("GET", "/api/drivers", passenger, null, 403);
	}

	@Test
	void sameEmailCanHaveIndependentAccountsInDifferentWorkspaces() throws Exception {
		String email = "shared-" + UUID.randomUUID() + "@example.com";
		String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder()
				.encode("DispatcherPass123");
		db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,'PASSENGER')", "Shared Person", email,
				hash);
		db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,'DISPATCHER')", "Shared Person", email,
				hash);
		var passengerLogin = mvc
				.perform(post("/api/auth/login").header("X-Shuttle-Request", "1").header("X-Shuttle-Role", "PASSENGER")
						.contentType("application/json")
						.content(json.writeValueAsString(Map.of("email", email, "password", "DispatcherPass123"))))
				.andExpect(status().isOk()).andReturn();
		assertThat(json.readTree(passengerLogin.getResponse().getContentAsString()).get("role").asText())
				.isEqualTo("PASSENGER");
		var dispatcherLogin = mvc
				.perform(post("/api/auth/login").header("X-Shuttle-Request", "1").header("X-Shuttle-Role", "DISPATCHER")
						.contentType("application/json")
						.content(json.writeValueAsString(Map.of("email", email, "password", "DispatcherPass123"))))
				.andExpect(status().isOk()).andReturn();
		assertThat(json.readTree(dispatcherLogin.getResponse().getContentAsString()).get("role").asText())
				.isEqualTo("DISPATCHER");
	}

	@Test
	void passengerCannotReadAnotherPassengersTrip() throws Exception {
		JsonNode t = book();
		var request = post("/api/auth/register").header("X-Shuttle-Request", "1").contentType("application/json")
				.content(json.writeValueAsString(Map.of("name", "Other Passenger", "email",
						UUID.randomUUID() + "@example.com", "password", "AnotherLongPassword1", "role", "DISPATCHER")));
		var result = mvc.perform(request).andExpect(status().isOk()).andReturn();
		Cookie other = sessionCookie(result);
		assertThat(json.readTree(result.getResponse().getContentAsString()).get("role").asText())
				.isEqualTo("PASSENGER");
		call("GET", "/api/trips/" + t.get("id").asLong(), other, null, 404);
	}

	@Test
	void conflictsAndCapacityPreventDoubleAssignments() throws Exception {
		assign(book());
		JsonNode second = book();
		call("PUT", "/api/trips/" + second.get("id").asLong() + "/assignment", dispatch,
				Map.of("driverId", driverId, "version", 0), 409);
		long other = db.queryForObject("SELECT id FROM users WHERE email='driver2@shuttle.local'", Long.class);
		db.update("UPDATE vehicles SET seatbelts=1 WHERE id=(SELECT vehicle_id FROM users WHERE id=?)", other);
		call("PUT", "/api/trips/" + second.get("id").asLong() + "/assignment", dispatch,
				Map.of("driverId", other, "version", 0), 409);
	}

	@Test
	void staleVersionsAndInvalidTransitionsFail() throws Exception {
		JsonNode t = assign(book());
		long id = t.get("id").asLong();
		call("PUT", "/api/trips/" + id + "/status", driver, Map.of("status", "COMPLETED", "version", 1), 409);
		call("PUT", "/api/trips/" + id + "/assignment", dispatch, Map.of("driverId", driverId, "version", 0), 409);
		t = state(t, "ACCEPTED");
		t = state(t, "EN_ROUTE");
		t = state(t, "ARRIVING");
		t = state(t, "BOARDING");
		call("PUT", "/api/trips/" + id + "/status", passenger,
				Map.of("status", "CANCELLED", "version", t.get("version").asInt()), 409);
	}

	@Test
	void routeChangesAreAuditedAndDeclinesReturnToDispatch() throws Exception {
		JsonNode t = assign(book());
		long id = t.get("id").asLong();
		t = call("PUT", "/api/trips/" + id + "/route", dispatch,
				Map.of("pickupId", 5, "destinationId", 2, "viaId", 6, "notes", "Use west entrance", "version", 1), 200);
		assertThat(t.get("via").get("id").asLong()).isEqualTo(6);
		assertThat(t.get("dispatchNotes").asText()).isEqualTo("Use west entrance");
		state(t, "REQUESTED");
		JsonNode declined = call("GET", "/api/trips/" + id, dispatch, null, 200);
		assertThat(declined.get("driverId").isNull()).isTrue();
		assertThat(declined.get("status").asText()).isEqualTo("REQUESTED");
		call("GET", "/api/trips/" + id, driver, null, 404);
	}

	@Test
	void locationAndFiveMinuteAlertArePersistedOnce() throws Exception {
		JsonNode t = state(state(assign(book()), "ACCEPTED"), "EN_ROUTE");
		long id = t.get("id").asLong();
		for (int eta : List.of(9, 5, 4, 3))
			call("PUT", "/api/trips/" + id + "/location", driver, Map.of("lat", 40.7, "lng", -73.9, "etaMinutes", eta),
					200);
		JsonNode latest = call("GET", "/api/trips/" + id, passenger, null, 200);
		assertThat(latest.get("driverLat").asDouble()).isEqualTo(40.7);
		assertThat(latest.get("etaMinutes").asInt()).isEqualTo(3);
		assertThat(
				db.queryForObject("SELECT COUNT(*) FROM notifications WHERE trip_id=? AND kind LIKE 'ARRIVING_SOON_%'",
						Integer.class, id))
				.isEqualTo(1);
		call("PUT", "/api/trips/" + id + "/location", driver2, Map.of("lat", 40.7, "lng", -73.9, "etaMinutes", 5), 404);
		call("PUT", "/api/trips/" + id + "/location", driver, Map.of("lat", 999, "lng", -73.9, "etaMinutes", 5), 400);
	}

	@Test
	void cancellationAndReceiptAvailability() throws Exception {
		JsonNode t = book();
		long id = t.get("id").asLong();
		call("GET", "/api/trips/" + id + "/receipt", passenger, null, 409);
        call("GET", "/api/trips/" + id + "/receipt", dispatch, null, 409);
		call("PUT", "/api/trips/" + id + "/status", passenger, Map.of("status", "CANCELLED", "version", 0), 200);
		call("PUT", "/api/trips/" + id + "/assignment", dispatch, Map.of("driverId", driverId, "version", 1), 409);
	}

	@Test
	void enRouteRideCannotBeReassigned() throws Exception {
		JsonNode trip = state(state(assign(book()), "ACCEPTED"), "EN_ROUTE");
		long other = call("GET", "/api/auth/me", driver2, null, 200).get("id").asLong();
		call("PUT", "/api/trips/" + trip.get("id") + "/assignment", dispatch,
				Map.of("driverId", other, "version", trip.get("version").asInt()), 409);
	}

	@Test
	void releasingOneSharedRideLeavesTheOtherDriveable() throws Exception {
		var booking = booking();
		booking.put("rideType", "SHARED");
		long first = call("POST", "/api/trips", passenger, booking, 200).get("id").asLong();
		booking.put("requestKey", UUID.randomUUID().toString());
		long second = call("POST", "/api/trips", passenger, booking, 200).get("id").asLong();
		call("POST", "/api/shared-rides", dispatch, Map.of("driverId", driverId, "tripIds", List.of(first, second)),
				200);
		state(call("GET", "/api/trips/" + first, driver, null, 200), "REQUESTED");
		assertThat(call("GET", "/api/trips/" + first, dispatch, null, 200).get("sharedGroupId").isNull()).isTrue();
		var attention = call("GET", "/api/trips/queue?status=attention", dispatch, null, 200);
		assertThat(attention.path("attentionReasons").path(String.valueOf(first)).asText()).contains("released");
		var remaining = state(call("GET", "/api/trips/" + second, driver, null, 200), "ACCEPTED");
		state(remaining, "EN_ROUTE");
		assertThat(call("GET", "/api/trips/" + second + "/shared-itinerary", driver, null, 200).size()).isEqualTo(2);
	}

	@Test
	void sharedPreviewIsReadOnlyAndDetourCapIsEnforced() throws Exception {
		var body = booking();
		body.put("rideType", "SHARED");
		long first = call("POST", "/api/trips", passenger, body, 200).path("id").asLong();
		body.put("requestKey", UUID.randomUUID().toString());
		long second = call("POST", "/api/trips", passenger, body, 200).path("id").asLong();
		var group = Map.of("driverId", driverId, "tripIds", List.of(first, second), "maxDetourMinutes", 0);
		var preview = call("POST", "/api/shared-rides/preview", dispatch, group, 200);
		assertThat(preview.path("riders").size()).isEqualTo(2);
		assertThat(preview.path("allowed").asBoolean()).isFalse();
		assertThat(call("GET", "/api/trips/" + first, dispatch, null, 200).path("status").asText())
				.isEqualTo("REQUESTED");
		call("POST", "/api/shared-rides", dispatch, group, 409);
	}

	@Test
	void tripIssueCanBeAssignedAndResolved() throws Exception {
		JsonNode t = book();
		String path = "/api/trips/" + t.path("id") + "/reports";
		var body = Map.of("category", "LOST_ITEM", "description", "Blue suitcase", "requestKey",
				UUID.randomUUID().toString());
		call("POST", path, driver2, body, 404);
		call("POST", path, passenger, body, 409);
		t = assign(t);
		for (String step : List.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING")) {
			t = state(t, step);
			call("POST", path, passenger, body, 409);
		}
		t = state(t, "IN_TRANSIT");
		long id = call("POST", path, passenger, body, 200).path("id").asLong();
		state(t, "COMPLETED");
		assertThat(call("POST", path, passenger, body, 200).path("id").asLong()).isEqualTo(id);
		call("GET", "/api/reports", passenger, null, 403);
		long assignee = call("GET", "/api/auth/me", dispatch, null, 200).path("id").asLong();
		call("PUT", "/api/reports/" + id, dispatch, Map.of("assigneeId", assignee, "version", 0), 200);
		call("PUT", "/api/reports/" + id, dispatch,
				Map.of("assigneeId", assignee, "resolution", "Returned to passenger", "version", 1), 200);
		var record = call("GET", path, passenger, null, 200).get(0);
		assertThat(record.path("resolution").asText()).isEqualTo("Returned to passenger");
		assertThat(call("GET", "/api/reports?resolved=true", dispatch, null, 200).path("content").get(0).path("id")
				.asLong()).isEqualTo(id);
	}

	@Test
	void fareBalanceFollowsRouteChangesAndConfirmedRefunds() throws Exception {
		var trip = book();
		long id = trip.path("id").asLong();
		String path = "/api/trips/" + id;
		long paid = trip.path("fareXof").asLong() + 100;
		var entry = new HashMap<String, Object>(Map.of("kind", "PAYMENT", "provider", "WAVE", "reference",
				"balance-test", "amountXof", paid, "status", "CONFIRMED"));
		call("POST", path + "/transactions", dispatch, entry, 200);
		assertThat(call("GET", path, passenger, null, 200).path("balanceXof").asLong()).isEqualTo(-100);
		entry.put("kind", "REFUND");
		entry.put("amountXof", 100);
		entry.put("status", "PENDING");
		call("POST", path + "/transactions", dispatch, entry, 200);
		assertThat(call("GET", path, dispatch, null, 200).path("balanceXof").asLong()).isEqualTo(-100);
		assertThat(call("GET", "/api/trips/queue?status=attention", dispatch, null, 200).path("attentionReasons")
				.path(String.valueOf(id)).asText()).contains("refund");
		entry.put("status", "CONFIRMED");
		call("POST", path + "/transactions", dispatch, entry, 200);
		var edited = call("PUT", path + "/route", passenger, Map.of("pickupId", 4, "viaId", 6, "destinationId", 2,
				"notes", "", "version", trip.path("version").asInt()), 200);
		assertThat(edited.path("balanceXof").asLong()).isEqualTo(edited.path("fareXof").asLong() - paid + 100);
	}

	@Test
	void fullVehicleDropsOffBeforeSecondPickup() throws Exception {
		var b = booking();
		b.put("rideType", "SHARED");
		b.put("passengers", 6);
		long first = call("POST", "/api/trips", passenger, b, 200).get("id").asLong();
		b.put("requestKey", UUID.randomUUID().toString());
		long second = call("POST", "/api/trips", passenger, b, 200).get("id").asLong();
		var itinerary = call("POST", "/api/shared-rides", dispatch,
				Map.of("driverId", driverId, "tripIds", List.of(first, second)), 200).get("itinerary");
		assertThat(itinerary.get(1).get("type").asText()).isEqualTo("DROPOFF");
		assertThat(itinerary.get(2).get("type").asText()).isEqualTo("PICKUP");
		var a = state(call("GET", "/api/trips/" + first, driver, null, 200), "ACCEPTED");
		var other = state(call("GET", "/api/trips/" + second, driver, null, 200), "ACCEPTED");
		for (String step : List.of("EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT"))
			a = state(a, step);
		call("PUT", "/api/trips/" + second + "/status", driver,
				Map.of("status", "EN_ROUTE", "version", other.get("version").asInt()), 409);
		state(a, "COMPLETED");
		state(other, "EN_ROUTE");
	}

	@Test
	void destinationEditPreservesConfirmedStop() throws Exception {
		JsonNode t = assign(book());
		String path = "/api/trips/" + t.get("id") + "/route";
		t = call("PUT", path, dispatch,
				Map.of("pickupId", 4, "viaId", 6, "destinationId", 1, "notes", "", "version", t.get("version").asInt()),
				200);
		for (String status : List.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT", "ARRIVED_AT_STOP",
				"CONFIRM_STOP"))
			t = state(t, status);
		var change = Map.of("pickupId", 4, "viaId", 6, "destinationId", 2, "notes", "", "version",
				t.get("version").asInt());
		var preview = call("POST", path + "/preview", passenger, change, 200);
		t = call("PUT", path, passenger, change, 200);
		assertThat(t.get("viaCompleted").asBoolean()).isTrue();
		assertThat(t.get("fareCents")).isEqualTo(preview.get("usdCents"));
		state(t, "COMPLETED");
	}

	@Test
	void providerReferencesAreIdempotentAndRefundsCannotExceedCollections() throws Exception {
		String path = "/api/trips/" + book().get("id") + "/transactions";
		var entry = new HashMap<String, Object>(Map.of("kind", "PAYMENT", "provider", "WAVE", "reference",
				"test-payment", "amountXof", 500, "status", "CONFIRMED"));
		call("POST", path, passenger, entry, 403);
		call("POST", path, dispatch, entry, 200);
		call("POST", path, dispatch, entry, 200);
		entry.put("kind", "REFUND");
		entry.put("status", "PENDING");
		entry.put("reference", "test-refund");
		entry.put("amountXof", 1);
		call("POST", path, dispatch, entry, 409);
		entry.put("reference", "test-payment");
		entry.put("amountXof", 501);
		call("POST", path, dispatch, entry, 409);
		entry.put("amountXof", 500);
		call("POST", path, dispatch, entry, 200);
		entry.put("status", "CONFIRMED");
		call("POST", path, dispatch, entry, 200);
		assertThat(call("GET", path, passenger, null, 200).size()).isEqualTo(2);
	}

	@Test
	void partialRefundsKeepOriginalReceiptAndDistinctRetryKeys() throws Exception {
		String path = "/api/trips/" + book().path("id").asLong() + "/transactions";
		var entry = new HashMap<String, Object>(Map.of("kind", "PAYMENT", "provider", "WAVE", "reference", "receipt-1",
				"amountXof", 500, "status", "CONFIRMED"));
		call("POST", path, dispatch, entry, 200);
		entry.put("paymentId", call("GET", path, dispatch, null, 200).get(0).path("id").asLong());
		entry.put("kind", "REFUND");
		entry.put("amountXof", 200);
		entry.put("status", "PENDING");
		String key = UUID.randomUUID().toString();
		entry.put("refundKey", key);
		call("POST", path, dispatch, entry, 200);
		call("POST", path, dispatch, entry, 200);
		var refund = call("GET", path, dispatch, null, 200).get(0);
		assertThat(refund.path("refundKey").asText()).isEqualTo(key);
		assertThat(refund.path("reference").asText()).isEqualTo("receipt-1");
		entry.put("status", "CONFIRMED");
		call("POST", path, dispatch, entry, 200);
		entry.put("refundKey", UUID.randomUUID().toString());
		entry.put("amountXof", 301);
		call("POST", path, dispatch, entry, 409);
		entry.put("amountXof", 300);
		call("POST", path, dispatch, entry, 200);
		assertThat(call("GET", path, dispatch, null, 200).size()).isEqualTo(3);
	}

	@Test
	void confirmedPeriodSettlementRecordsMethodAndExactAmount() throws Exception {
		JsonNode t = assign(book());
		for (String status : List.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT", "COMPLETED"))
			t = state(t, status);
		// Simulate a pickup in the previous month and completion just after midnight in
		// Bamako.
		var today = java.time.LocalDate.of(2026, 12, 1);
		db.update("UPDATE trips SET pickup_at=?,completed_at=? WHERE id=?",
				java.sql.Timestamp.from(Instant.parse("2026-11-30T23:50:00Z")),
				java.sql.Timestamp.from(Instant.parse("2026-12-01T00:01:00Z")), t.get("id").asLong());
		String completion = "?from=2026-12-01&to=2026-12-01";
		assertThat(call("GET", "/api/earnings/driver" + completion, driver, null, 200).path("completedRides").asInt())
				.isOne();
		assertThat(call("GET", "/api/finance" + completion, dispatch, null, 200).path("rides").asInt()).isOne();
		assertThat(call("GET", "/api/earnings/dispatcher" + completion, dispatch, null, 200).path("drivers").get(0)
				.path("completedRides").asInt()).isOne();
		String period = "driverId=" + driverId + "&from=" + today + "&to=" + today;
		var preview = call("GET", "/api/earnings/payouts/preview?" + period, dispatch, null, 200);
		assertThat(preview.get("rides").asInt()).isEqualTo(1);
		var payout = Map.of("driverId", driverId, "from", today.toString(), "to", today.toString(), "amount", 3000,
				"method", "Wave", "currency", "XOF", "settlementKey", preview.get("key").asText());
		var keyed = new HashMap<String, Object>(payout);
		keyed.put("requestId", UUID.randomUUID().toString());
		var payment = call("POST", "/api/earnings/payouts", dispatch, keyed, 200);
		assertThat(call("POST", "/api/earnings/payouts", dispatch, keyed, 200)).isEqualTo(payment);
		keyed.put("amount", 3100);
		call("POST", "/api/earnings/payouts", dispatch, keyed, 409);
		assertThat(db.queryForObject("SELECT method FROM driver_payouts WHERE id=?", String.class,
				payment.get("id").asLong())).isEqualTo("Wave");
		db.update("UPDATE driver_payouts SET paid_at=? WHERE id=?",
				java.sql.Timestamp.from(Instant.parse("2026-12-04T00:01:00Z")), payment.get("id").asLong());
		String paid = "?from=2026-12-04&to=2026-12-04";
		assertThat(call("GET", "/api/earnings/driver" + completion, driver, null, 200).path("paidXofUnits").asLong())
				.isZero();
		assertThat(call("GET", "/api/earnings/driver" + paid, driver, null, 200).path("paidXofUnits").asLong())
				.isEqualTo(3000L);
		assertThat(call("GET", "/api/finance" + paid, dispatch, null, 200).path("payouts").asLong()).isEqualTo(3000L);
		assertThat(call("GET", "/api/earnings/payouts" + paid, dispatch, null, 200).path("totalElements").asInt())
				.isOne();
		call("POST", "/api/earnings/payouts", dispatch, payout, 409);
	}

	@Test
	void pushKeyAndSubscriptionValidation() throws Exception {
		assertThat(call("GET", "/api/push/key", passenger, null, 200).get("publicKey").asText()).hasSizeGreaterThan(60);
		call("POST", "/api/push/subscribe", passenger,
				Map.of("endpoint", "https://127.0.0.1/admin", "keys", Map.of("p256dh", "invalid", "auth", "invalid")),
				400);
		assertThatThrownBy(() -> Push.validateEndpoint("https://fcm.googleapis.com.evil.test/push"))
				.isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
	}

	@Test
	void dispatcherCanAssignAndUnassignDriverVehicles() throws Exception {
		JsonNode vehicle = call("POST", "/api/vehicles", dispatch, Map.of("year", 2024, "make", "Toyota", "model",
				"Hiace", "color", "White", "doors", "4 doors", "seatbelts", 12, "wheelchairRamp", false), 200);
		long vehicleId = vehicle.get("id").asLong();
		JsonNode assigned = call("POST", "/api/vehicles/" + vehicleId + "/assignDriver/" + driverId, dispatch, null,
				200);
		assertThat(assigned.get("driverId").asLong()).isEqualTo(driverId);
		JsonNode drivers = call("GET", "/api/drivers", dispatch, null, 200);
		assertThat(drivers.findValue("vehicleId").asLong()).isEqualTo(vehicleId);
		JsonNode cleared = call("DELETE", "/api/vehicles/" + vehicleId + "/driver", dispatch, null, 200);
		assertThat(cleared.get("driverId").isNull()).isTrue();
	}

	@Test
	void accessChangesTakeEffectOnExistingSessions() throws Exception {
		long actor = call("GET", "/api/auth/me", dispatch, null, 200).path("id").asLong();
		db.update(
				"INSERT INTO users(name,email,password_hash,role) SELECT 'Other','other@shuttle.local',password_hash,'DISPATCHER' FROM users WHERE id=?",
				actor);
		long other = db.queryForObject("SELECT id FROM users WHERE email='other@shuttle.local'", Long.class);
		Cookie operator = login("other");
		call("GET", "/api/control/audit", passenger, null, 403);
		call("GET", "/api/control/accounts", driver, null, 403);
		call("GET", "/api/control/accounts", operator, null, 403);
		call("GET", "/api/operations/metrics", operator, null, 403);
		call("GET", "/api/active-staff/page", operator, null, 403);
		call("GET", "/api/drivers", operator, null, 403);
		var roster = call("GET", "/api/drivers?summary=true", operator, null, 200);
		assertThat(roster.get(0).has("email")).isFalse();
		call("GET", "/api/trips/queue", operator, null, 200);
		call("GET", "/api/finance?from=2026-10-01&to=2026-10-31", operator, null, 403);
		var change = Map.of("previous", "DISPATCHER", "access", "MANAGER");
		call("PUT", "/api/control/accounts/" + actor, dispatch, change, 400);
		call("PUT", "/api/control/accounts/" + other, dispatch, change, 200);
		call("PUT", "/api/control/accounts/" + other, dispatch, change, 409);
		call("GET", "/api/operations/metrics", operator, null, 200);
		call("GET", "/api/control/audit", operator, null, 403);
		assertThat(call("GET", "/api/control/audit", dispatch, null, 200).toString()).contains("MANAGER")
				.doesNotContain(password);
		call("PUT", "/api/control/accounts/" + other, dispatch, Map.of("previous", "MANAGER", "access", "DISPATCHER"),
				200);
		call("GET", "/api/operations/metrics", operator, null, 403);
	}

	@Test
	void changedBookingCannotReuseAReservationKey() throws Exception {
		var body = booking();
		var ride = call("POST", "/api/trips", passenger, body, 200);
		body.put("notes", "Different pickup instructions");
		call("POST", "/api/trips", passenger, body, 409);
		assertThat(db.queryForObject("SELECT COUNT(*) FROM trips", Integer.class)).isOne();
		assertThat(call("GET", "/api/control/audit", dispatch, null, 200).toString())
				.doesNotContain("Different pickup instructions");
	}

	@Test
	void reconciliationSeparatesServiceDateAndCashDate() throws Exception {
		long ride = book().path("id").asLong();
		db.update("UPDATE trips SET status='COMPLETED',completed_at='2025-11-01 12:00:00',fare_xof=3000 WHERE id=?",
				ride);
		String path = "/api/trips/" + ride + "/transactions";
		var payment = new HashMap<String, Object>(Map.of("provider", "CASH", "kind", "PAYMENT", "amountXof", 3000,
				"reference", "receipt-2", "status", "CONFIRMED"));
		call("POST", path, dispatch, payment, 200);
		payment.put("amountXof", 500);
		payment.put("kind", "REFUND");
		call("POST", path, dispatch, payment, 200);
		db.update("UPDATE trip_transactions SET confirmed_at='2025-11-03 11:00:00' WHERE trip_id=?", ride);
		var day = call("GET", "/api/finance?from=2025-11-01&to=2025-11-01", dispatch, null, 200);
		assertThat(day.path("outstanding").asLong()).isEqualTo(500);
		assertThat(day.path("unmatched").asLong()).isOne();
		assertThat(day.path("payments").asLong()).isZero();
		var paid = call("GET", "/api/finance?from=2025-11-03&to=2025-11-03", dispatch, null, 200);
		assertThat(paid.path("payments").asLong() - paid.path("refunds").asLong()).isEqualTo(2500);
		assertThat(paid.path("rides").asLong()).isZero();
	}

	@Test
	void staffPayAndExpensesAreCountedExactlyOnce() throws Exception {
		long actor = call("GET", "/api/auth/me", dispatch, null, 200).path("id").asLong();
		db.update(
				"INSERT INTO staff_members(first_name,last_name,position_code,updated_by) VALUES('Test','Staff','OTHER',?)",
				actor);
		long member = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		String today = java.time.LocalDate.now(ReportDates.ZONE).toString();
		var staff = Map.of("staffId", member, "from", today, "to", today, "amount", 4500, "method", "Cash", "currency",
				"XOF", "requestId", UUID.randomUUID().toString());
		var expense = Map.of("category", "OTHER", "date", today, "description", "Test supplies", "amount", 1500,
				"requestId", UUID.randomUUID().toString());
		for (int i = 0; i < 2; i++) {
			call("POST", "/api/earnings/payouts", dispatch, staff, 200);
			call("POST", "/api/finance/expenses", dispatch, expense, 200);
		}
		var totals = call("GET", "/api/finance?from=" + today + "&to=" + today, dispatch, null, 200);
		assertThat(totals.path("staff").asLong()).isEqualTo(4500);
		assertThat(totals.path("overhead").asLong()).isEqualTo(1500);
		assertThat(totals.path("payouts").asLong()).isZero();
	}

	@Test
	void vehicleAndDriverStayLinkedDuringRide() throws Exception {
		var trip = assign(book());
		long vehicle = db.queryForObject("SELECT vehicle_id FROM users WHERE id=?", Long.class, driverId);
		call("DELETE", "/api/vehicles/" + vehicle + "/driver", dispatch, null, 409);
		call("DELETE", "/api/vehicles/" + vehicle, dispatch, null, 409);
		call("PUT", "/api/drivers/" + driverId + "/status", dispatch, Map.of("active", false), 409);
		assertThat(db.queryForObject("SELECT vehicle_id FROM users WHERE id=?", Long.class, driverId))
				.isEqualTo(vehicle);
	}

	@Test
	void dutyAndMapArePrivateAndExpire() throws Exception {
		var t = book();
		call("GET", "/api/live-map", driver, null, 403);
		call("GET", "/api/live-map", passenger, null, 403);
		call("PUT", "/api/availability", passenger, Map.of("status", "ONLINE"), 403);
		call("PUT", "/api/availability", driver, Map.of("status", "BREAK"), 200);
		String path = "/api/trips/" + t.path("id").asLong();
		call("PUT", path + "/assignment", dispatch, Map.of("version", 0, "driverId", driverId), 409);
		var point = Map.of("lat", 12.641, "lng", -8.002);
		call("PUT", "/api/availability/location", driver, point, 409);
		call("PUT", "/api/availability/preference", driver, Map.of("enabled", false), 200);
        var online=Map.of("status","ONLINE","position",point);
        call("PUT", "/api/availability", driver, online, 409);
        call("PUT", "/api/availability/preference", driver, Map.of("enabled",true), 200);
        call("PUT", "/api/availability", driver, Map.of("status","ONLINE"), 400);
        call("PUT", "/api/availability", driver, online, 200);
        call("PUT", "/api/availability/preference",driver,Map.of("enabled",false),409);
		call("PUT", "/api/availability/location", driver, point, 200);
		var map = call("GET", "/api/live-map", dispatch, null, 200);
		assertThat(map.path("drivers").toString()).contains("12.641").doesNotContain("email", "phone");
		assertThat(map.path("trips").size()).isOne();
		db.update("UPDATE users SET map_at=NOW()-INTERVAL 3 MINUTE WHERE id=?", driverId);
		assertThat(call("GET", "/api/live-map", dispatch, null, 200).path("drivers").toString())
				.doesNotContain("12.641");
		call("PUT", "/api/availability/location", driver, point, 200);
        var assigned=assign(t);
        assertThat(call("GET",path,passenger,null,200).path("driverLat").isNull()).isTrue();
        var accepted=state(assigned,"ACCEPTED");
        assertThat(call("GET",path,passenger,null,200).path("driverLat").asDouble()).isEqualTo(12.641);
        call("PUT","/api/availability",driver,Map.of("status","OFFLINE"),409);
        call("PUT","/api/availability",driver,Map.of("status","BREAK"),409);
        call("PUT","/api/availability/preference",driver,Map.of("enabled",false),409);
        db.update("UPDATE users SET map_at=NOW()-INTERVAL 3 MINUTE WHERE id=?",driverId);
        assertThat(call("GET",path,passenger,null,200).path("driverLat").isNull()).isTrue();
        call("PUT","/api/availability/location",driver,point,200);
        state(accepted,"REQUESTED");
        assertThat(call("GET",path,passenger,null,200).path("driverLat").isNull()).isTrue();
        call("PUT", "/api/availability",driver,Map.of("status","OFFLINE"),200);
		db.update("UPDATE users SET duty='ONLINE',duty_seen=NOW()-INTERVAL 6 MINUTE WHERE id=?", driverId);
		assertThat(call("PUT", "/api/availability/heartbeat", driver, null, 200).path("status").asText())
				.isEqualTo("OFFLINE");
	}

	@Test
	void serviceCreatesOnlyOneExpenseAndReplacesOldReminder() throws Exception {
		long vehicle = db.queryForObject("SELECT vehicle_id FROM users WHERE id=?", Long.class, driverId);
		var today = java.time.LocalDate.now(ReportDates.ZONE);
		var item = new HashMap<String, Object>(
				Map.of("vehicleId", vehicle, "kind", "OIL", "date", today.toString(), "km", 1234, "nextKm", 1500,
						"cost", 2000, "notes", "Oil filter", "requestId", UUID.randomUUID().toString()));
		call("POST", "/api/fleet-care/services", driver, item, 403);
		call("POST", "/api/fleet-care/services", dispatch, item, 200);
		call("POST", "/api/fleet-care/services", dispatch, item, 200);
		assertThat(call("GET", "/api/fleet-care/summary", dispatch, null, 200).path("service").asInt()).isOne();
		assertThat(call("GET", "/api/fleet-care?due=true", dispatch, null, 200).path("total").asInt()).isOne();
		assertThat(
				call("GET", "/api/finance?from=" + today + "&to=" + today, dispatch, null, 200).path("fleet").asInt())
				.isEqualTo(2000);
		item.put("cost", 0);
		call("POST", "/api/fleet-care/services", dispatch, item, 409);
		item.put("requestId", UUID.randomUUID().toString());
		item.put("nextKm", 7000);
		call("POST", "/api/fleet-care/services", dispatch, item, 200);
		assertThat(call("GET", "/api/fleet-care?due=true", dispatch, null, 200).path("total").asInt()).isZero();
		assertThat(call("GET", "/api/fleet-care?search=filter", dispatch, null, 200).path("total").asInt())
				.isEqualTo(2);
	}

    private void uploadExpiry(String path,String date,int status,boolean insurance) throws Exception {
        var req=multipart(path).file(new org.springframework.mock.web.MockMultipartFile("file","test.pdf","application/pdf","%PDF-test".getBytes()));
        req.cookie(dispatch).header("X-Shuttle-Request","1");
        if(date!=null)req.param("expires",date);
        if(insurance)req.param("insurance","true").param("description","Policy").param("requestId",UUID.randomUUID().toString());
        mvc.perform(req).andExpect(status().is(status));
    }

    @Test
    void expiredDocumentsBlockWorkUntilRenewal() throws Exception {
        String license="/api/drivers/"+driverId+"/license";
        long vehicle=db.queryForObject("SELECT vehicle_id FROM users WHERE id=?",Long.class,driverId);
        String policy="/api/vehicles/"+vehicle+"/documents";
        String assignVehicle="/api/vehicles/"+vehicle+"/assignDriver/"+driverId;
        String past="2020-01-01", future="2099-01-01";
        uploadExpiry(policy,null,400,true);
        uploadExpiry(policy,past,200,true);
        call("POST",assignVehicle,dispatch,null,409);
        var presence=call("GET","/api/availability",driver,null,200);
        assertThat(presence.path("insuranceExpires").asText()).isEqualTo(past);
        var online=Map.of("status","ONLINE","position",Map.of("lat",12.5,"lng",-8.0));
        call("PUT","/api/availability",driver,online,409);
        db.update("UPDATE users SET duty='OFFLINE' WHERE role='DRIVER' AND id<>?",driverId);
        var ride=book();
        String path="/api/trips/"+ride.get("id");
        var body=Map.of("driverId",driverId,"version",0);
        call("PUT",path+"/assignment",dispatch,body,409);
        call("PUT","/api/trips/auto-assign",dispatch,Map.of("enabled",true),200);
        automation.sweep();
        assertThat(call("GET",path,dispatch,null,200).path("driverId").isNull()).isTrue();
        uploadExpiry(policy,future,200,true);
        assertThat(call("GET","/api/fleet-care/summary",dispatch,null,200).path("documents").asInt()).isZero();
        uploadExpiry(license,null,400,false);
        uploadExpiry(license,past,200,false);
        call("PUT",path+"/assignment",dispatch,body,409);
        assertThat(call("GET","/api/trips/queue",dispatch,null,200).path("documentAlerts").toString()).contains("LICENSE");
        assertThat(call("GET",path+"/assignment-options",dispatch,null,200).size()).isZero();
        call("PUT","/api/fleet-care/documents/LICENSE/"+driverId,dispatch,Map.of(),400);
        uploadExpiry(license,future,200,false);
        call("PUT","/api/availability",driver,online,200);
        var assigned=assign(ride);
        uploadExpiry(license,past,200,false);
        call("PUT",path+"/status",driver,Map.of("status","ACCEPTED","version",1),409);
        state(assigned,"REQUESTED");
    }

    @Test
    void insuranceMustCoverTheScheduledPickup() throws Exception {
        long vehicle=db.queryForObject("SELECT vehicle_id FROM users WHERE id=?",Long.class,driverId);
        uploadExpiry("/api/vehicles/"+vehicle+"/documents",java.time.LocalDate.now(ReportDates.ZONE).toString(),200,true);
        var b=booking();
        b.put("pickupAt",Instant.now().plusSeconds(172800).toString());
        var ride=call("POST","/api/trips",passenger,b,200);
        call("PUT","/api/trips/"+ride.get("id")+"/assignment",dispatch,Map.of("driverId",driverId,"version",0),409);
    }

	@Test
	void expiryDatesAreScopedByDocumentType() throws Exception {
		db.update(
				"INSERT INTO driver_documents(driver_id,file_name,content_type,file_size,content) VALUES(?,'test.pdf','application/pdf',1,'a')",
				driverId);
		db.update(
				"INSERT INTO vehicle_documents(vehicle_id,uploaded_by,request_id,description,file_name,content_type,content) SELECT vehicle_id,id,UUID(),'Insurance','test.pdf','application/pdf','a' FROM users WHERE id=?",
				driverId);
		long doc = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		var expired = Map.of("expires", "2020-01-01");
		call("PUT", "/api/fleet-care/documents/LICENSE/" + driverId, driver, expired, 403);
		call("PUT", "/api/fleet-care/documents/LICENSE/" + driverId, dispatch, expired, 200);
		call("PUT", "/api/fleet-care/documents/VEHICLE/" + doc, dispatch, expired, 200);
		var result = call("GET", "/api/fleet-care?documents=true&due=true", dispatch, null, 200);
		assertThat(result.path("total").asInt()).isEqualTo(2);
		assertThat(result.toString()).doesNotContain("content");
		call("PUT", "/api/fleet-care/documents/VEHICLE/" + doc, dispatch, Map.of("expires", "2099-01-01"), 200);
		assertThat(call("GET", "/api/fleet-care/summary", dispatch, null, 200).path("documents").asInt()).isOne();
	}

    @Test
    void cashMustBeConfirmedByAssignedDriverBeforeDeparture() throws Exception {
        var b=booking();
        b.remove("paymentMethod");
        call("POST","/api/trips",passenger,b,400);
        b.put("paymentMethod","ORANGE_MONEY");
        call("POST","/api/trips",passenger,b,409);
        var t=assign(book());
        String path="/api/trips/"+t.path("id").asLong();
        for(String status:List.of("ACCEPTED","EN_ROUTE","ARRIVING")) t=state(t,status);
        var receipt=new HashMap<String,Object>();
        receipt.put("requestId",UUID.randomUUID());
        receipt.put("amountXof",t.path("fareXof").asLong());
        receipt.put("version",t.path("version").asInt());
        call("POST",path+"/cash",driver,receipt,409);
        t=state(t,"BOARDING");
        receipt.put("version",t.path("version").asInt());
        call("PUT",path+"/status",driver,Map.of("version",t.path("version").asInt(),"status","IN_TRANSIT"),409);
        call("POST",path+"/cash",driver2,receipt,404);
        call("POST",path+"/cash",passenger,receipt,403);
        receipt.put("amountXof",t.path("fareXof").asLong()+1);
        call("POST",path+"/cash",driver,receipt,409);
        receipt.put("amountXof",t.path("fareXof").asLong());
        var paid=call("POST",path+"/cash",driver,receipt,200);
        call("POST",path+"/cash",driver,receipt,200);
        receipt.put("requestId",UUID.randomUUID());
        call("POST",path+"/cash",driver,receipt,409);
        assertThat(paid.path("cashDueXof").asLong(-1)).isZero();
        assertThat(call("GET",path+"/transactions",passenger,null,200).size()).isOne();
        assertThat(call("PUT",path+"/status",driver,Map.of("version",paid.path("version").asInt(),"status","IN_TRANSIT"),200).path("status").asText()).isEqualTo("IN_TRANSIT");
    }

    @Test
    void hostedPaymentCreatesRideOnlyOnceAfterProviderConfirmation() throws Exception {
        var b=booking();
        b.put("paymentMethod","WAVE");
        long amount=call("GET","/api/fares/quote?pickupId=4&destinationId=1&rideType=REGULAR",passenger,null,200).path("xofAmount").asLong();
        var order=Map.of("series",Map.of("kind","SINGLE","frequency","NONE","bookings",List.of(b)),"amountXof",amount);
        call("POST","/api/payment/checkouts",passenger,order,409);
        org.mockito.Mockito.when(gateway.methods()).thenReturn(List.of("WAVE"));
        org.mockito.Mockito.when(gateway.create(org.mockito.ArgumentMatchers.eq("WAVE"),org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.eq(amount))).thenReturn(new HostedPayments.Session("wave_token","https://pay.wave.com/c/test"));
        var session=call("POST","/api/payment/checkouts",passenger,order,200);
        assertThat(call("POST","/api/payment/checkouts",passenger,order,200)).isEqualTo(session);
        var id=session.path("id").asText();
        var path="/api/payment/checkouts/"+id+"/verify";
        org.mockito.Mockito.when(gateway.verify("WAVE",id,"wave_token",amount)).thenReturn(HostedPayments.Result.PENDING,HostedPayments.Result.PAID);
        call("POST",path,driver,null,403);
        assertThat(call("POST",path,passenger,null,200).path("state").asText()).isEqualTo("PENDING");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM trips",Long.class)).isZero();
        db.update("UPDATE ride_checkouts SET checked_at=NULL WHERE id=?",id);
        var complete=call("POST",path,passenger,null,200);
        assertThat(complete.path("state").asText()).isEqualTo("PAID");
        assertThat(call("POST",path,passenger,null,200)).isEqualTo(complete);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM trips",Long.class)).isOne();
        var ride=call("GET","/api/trips/"+complete.path("tripId").asLong(),passenger,null,200);
        assertThat(ride.path("balanceXof").asLong(-1)).isZero();
        var t=assign(ride);
        for(String status:List.of("ACCEPTED","EN_ROUTE","ARRIVING","BOARDING","IN_TRANSIT")){
            t=state(t,status);
            assertThat(t.path("cashDueXof").isNull()).isTrue();
            assertThat(t.path("paymentMethod").isNull()).isTrue();
        }
    }

    @Autowired MobilePush mobile;
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @Test void nativeNotificationsFollowDeviceOwnershipAndPendingOffers() throws Exception {
        var device=Map.of("token","token:mobile-fixture","language","fr");
        call("POST","/api/push/mobile",dispatch,device,403);
        call("POST","/api/push/mobile",driver,device,200);
        call("POST","/api/push/mobile",driver,device,200);
        call("POST","/api/push/mobile",passenger,Map.of("token","passenger-fixture","language","en"),200);
        assertThat(mobile.pending()).isEmpty();
        var ride=assign(book());
        assertThat(mobile.pending()).hasSize(2);
        db.update("UPDATE trips SET offer_until=NOW()-INTERVAL 1 SECOND WHERE id=?",ride.path("id").asLong());
        assertThat(mobile.pending()).hasSize(1);
        call("DELETE","/api/push/mobile",passenger,null,200);
        assertThat(mobile.pending()).isEmpty();
        call("POST","/api/auth/logout",driver,null,200);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mobile_devices WHERE token='token:mobile-fixture'",Integer.class)).isZero();
    }
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @Test void nativeFixNeedsCurrentGrantAndStopsAtBreak() throws Exception {
        String grant="/api/availability/native-grant",path="/api/availability/native-fix";
        call("POST",grant,passenger,null,403);
        var token=call("POST",grant,driver,null,200).path("token").asText();
        var body=json.writeValueAsString(Map.of("latitude",12.333,"longitude",-8.4,"time",System.currentTimeMillis(),"source","native"));
        for(String key:List.of("invalid",token)){
            mvc.perform(post(path).header("X-Shuttle-Request","1").header("X-Shuttle-Location",key)
                .contentType("application/json").content(body)).andExpect(status().is(key.equals(token)?200:401));
        }
        assertThat(db.queryForObject("SELECT map_lat FROM users WHERE id=?",Double.class,driverId)).isEqualTo(12.333);
        call("PUT","/api/availability",driver,Map.of("status","BREAK"),200);
        mvc.perform(post(path).header("X-Shuttle-Request","1").header("X-Shuttle-Location",token)
                .contentType("application/json").content(body)).andExpect(status().isUnauthorized());
    }
}
