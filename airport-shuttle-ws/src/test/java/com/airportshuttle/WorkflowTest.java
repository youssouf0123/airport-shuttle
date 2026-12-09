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

@SpringBootTest(properties={"spring.datasource.url=jdbc:mysql://127.0.0.1:3306/airport_shuttle_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true","shuttle.seed-demo=true","app.email.enabled=false","shuttle.sms.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class WorkflowTest {
 @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate db;
 @Value("${shuttle.demo-password}") String password;
 Cookie passenger,dispatch,driver,driver2;long driverId;
 @BeforeEach void sessions()throws Exception{
  for(String table:List.of("push_deliveries","push_subscriptions","notifications","trip_events","trips"))db.update("DELETE FROM "+table);
  passenger=login("passenger");dispatch=login("dispatch");driver=login("driver");driver2=login("driver2");driverId=call("GET","/api/auth/me",driver,null,200).get("id").asLong();
 }
 Cookie login(String name)throws Exception{return sessionCookie(mvc.perform(post("/api/auth/login").header("X-Shuttle-Request","1").contentType("application/json").content(json.writeValueAsString(Map.of("email",name+"@shuttle.local","password",password)))).andExpect(status().isOk()).andReturn());}
 Cookie sessionCookie(MvcResult result){
  String header=result.getResponse().getHeader("Set-Cookie");
  var parsed=java.net.HttpCookie.parse(header).get(0);
  return new Cookie(parsed.getName(),parsed.getValue());
 }
 JsonNode call(String method,String path,Cookie session,Object body,int expected)throws Exception{
  var request=switch(method){case "POST"->post(path);case "PUT"->put(path);case "DELETE"->delete(path);default->get(path);};
  request.cookie(session).header("X-Shuttle-Request","1");if(body!=null)request.contentType("application/json").content(json.writeValueAsString(body));
  var response=mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse();String text=response.getContentAsString();return text.isEmpty()?json.nullNode():json.readTree(text);
 }
 Map<String,Object> booking(){return new HashMap<>(Map.of("pickupId",4,"destinationId",1,"flight","DL 204","pickupAt",Instant.now().plusSeconds(3600).toString(),"passengers",2,"bags",2,"notes","Two blue suitcases","requestKey",UUID.randomUUID().toString()));}
 JsonNode book()throws Exception{return call("POST","/api/trips",passenger,booking(),200);}
 JsonNode assign(JsonNode trip)throws Exception{return call("PUT","/api/trips/"+trip.get("id").asLong()+"/assignment",dispatch,Map.of("driverId",driverId,"version",trip.get("version").asInt()),200);}
 JsonNode state(JsonNode trip,String state)throws Exception{return call("PUT","/api/trips/"+trip.get("id").asLong()+"/status",driver,Map.of("status",state,"version",trip.get("version").asInt()),200);}
 @Test void fullJourneyPersistsReceiptAndAudit()throws Exception{
  JsonNode t=assign(book());long id=t.get("id").asLong();
  for(String s:List.of("ACCEPTED","EN_ROUTE","ARRIVING","BOARDING","IN_TRANSIT","COMPLETED"))t=state(t,s);
  assertThat(call("GET","/api/trips/"+id,passenger,null,200).get("status").asText()).isEqualTo("COMPLETED");
  mvc.perform(get("/api/trips/"+id+"/receipt").cookie(passenger)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("No confirmed payment recorded")));
  assertThat(call("GET","/api/trips/"+id+"/events",dispatch,null,200).size()).isEqualTo(8);
 }
 @Test void bookingsAreValidatedAndRetriesAreIdempotent()throws Exception{
  var b=booking();JsonNode first=call("POST","/api/trips",passenger,b,200);assertThat(call("POST","/api/trips",passenger,b,200).get("id")).isEqualTo(first.get("id"));
  b=booking();b.put("passengers",0);call("POST","/api/trips",passenger,b,400);
  b=booking();b.put("bags",13);call("POST","/api/trips",passenger,b,400);
  b=booking();b.put("destinationId",4);call("POST","/api/trips",passenger,b,400);
  b=booking();b.put("pickupAt",Instant.now().minusSeconds(60).toString());call("POST","/api/trips",passenger,b,400);
 }
 @Test void authenticationAndRolesAreEnforced()throws Exception{
  mvc.perform(get("/api/trips")).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/trips").cookie(passenger).contentType("application/json").content(json.writeValueAsString(booking()))).andExpect(status().isForbidden());
  call("POST","/api/trips",driver,booking(),403);
  JsonNode t=book();long id=t.get("id").asLong();call("PUT","/api/trips/"+id+"/assignment",passenger,Map.of("driverId",driverId,"version",0),403);
  call("GET","/api/trips/"+id,driver2,null,404);call("GET","/api/drivers",passenger,null,403);
 }
 @Test void sameEmailCanHaveIndependentAccountsInDifferentWorkspaces()throws Exception{
  String email="shared-"+UUID.randomUUID()+"@example.com";
  String hash=new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("DispatcherPass123");
  db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,'PASSENGER')","Shared Person",email,hash);
  db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,'DISPATCHER')","Shared Person",email,hash);
  var passengerLogin=mvc.perform(post("/api/auth/login").header("X-Shuttle-Request","1").header("X-Shuttle-Role","PASSENGER").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","DispatcherPass123")))).andExpect(status().isOk()).andReturn();
  assertThat(json.readTree(passengerLogin.getResponse().getContentAsString()).get("role").asText()).isEqualTo("PASSENGER");
  var dispatcherLogin=mvc.perform(post("/api/auth/login").header("X-Shuttle-Request","1").header("X-Shuttle-Role","DISPATCHER").contentType("application/json").content(json.writeValueAsString(Map.of("email",email,"password","DispatcherPass123")))).andExpect(status().isOk()).andReturn();
  assertThat(json.readTree(dispatcherLogin.getResponse().getContentAsString()).get("role").asText()).isEqualTo("DISPATCHER");
 }
 @Test void passengerCannotReadAnotherPassengersTrip()throws Exception{
  JsonNode t=book();var request=post("/api/auth/register").header("X-Shuttle-Request","1").contentType("application/json").content(json.writeValueAsString(Map.of("name","Other Passenger","email",UUID.randomUUID()+"@example.com","password","AnotherLongPassword1","role","DISPATCHER")));
  var result=mvc.perform(request).andExpect(status().isOk()).andReturn();Cookie other=sessionCookie(result);
  assertThat(json.readTree(result.getResponse().getContentAsString()).get("role").asText()).isEqualTo("PASSENGER");
  call("GET","/api/trips/"+t.get("id").asLong(),other,null,404);
 }
 @Test void conflictsAndCapacityPreventDoubleAssignments()throws Exception{
  assign(book());JsonNode second=book();call("PUT","/api/trips/"+second.get("id").asLong()+"/assignment",dispatch,Map.of("driverId",driverId,"version",0),409);
  long other=db.queryForObject("SELECT id FROM users WHERE email='driver2@shuttle.local'",Long.class);db.update("UPDATE vehicles SET seatbelts=1 WHERE id=(SELECT vehicle_id FROM users WHERE id=?)",other);
  call("PUT","/api/trips/"+second.get("id").asLong()+"/assignment",dispatch,Map.of("driverId",other,"version",0),409);
 }
 @Test void staleVersionsAndInvalidTransitionsFail()throws Exception{
  JsonNode t=assign(book());long id=t.get("id").asLong();call("PUT","/api/trips/"+id+"/status",driver,Map.of("status","COMPLETED","version",1),409);
  call("PUT","/api/trips/"+id+"/assignment",dispatch,Map.of("driverId",driverId,"version",0),409);
  t=state(t,"ACCEPTED");t=state(t,"EN_ROUTE");t=state(t,"ARRIVING");t=state(t,"BOARDING");
  call("PUT","/api/trips/"+id+"/status",passenger,Map.of("status","CANCELLED","version",t.get("version").asInt()),409);
 }
 @Test void routeChangesAreAuditedAndDeclinesReturnToDispatch()throws Exception{
  JsonNode t=assign(book());long id=t.get("id").asLong();
  t=call("PUT","/api/trips/"+id+"/route",dispatch,Map.of("pickupId",5,"destinationId",2,"viaId",6,"notes","Use west entrance","version",1),200);
  assertThat(t.get("via").get("id").asLong()).isEqualTo(6);assertThat(t.get("dispatchNotes").asText()).isEqualTo("Use west entrance");
  state(t,"REQUESTED");JsonNode declined=call("GET","/api/trips/"+id,dispatch,null,200);assertThat(declined.get("driverId").isNull()).isTrue();assertThat(declined.get("status").asText()).isEqualTo("REQUESTED");call("GET","/api/trips/"+id,driver,null,404);
 }
 @Test void locationAndFiveMinuteAlertArePersistedOnce()throws Exception{
  JsonNode t=state(state(assign(book()),"ACCEPTED"),"EN_ROUTE");long id=t.get("id").asLong();
  for(int eta:List.of(9,5,4,3))call("PUT","/api/trips/"+id+"/location",driver,Map.of("lat",40.7,"lng",-73.9,"etaMinutes",eta),200);
  JsonNode latest=call("GET","/api/trips/"+id,passenger,null,200);assertThat(latest.get("driverLat").asDouble()).isEqualTo(40.7);assertThat(latest.get("etaMinutes").asInt()).isEqualTo(3);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM notifications WHERE trip_id=? AND kind LIKE 'ARRIVING_SOON_%'",Integer.class,id)).isEqualTo(1);
  call("PUT","/api/trips/"+id+"/location",driver2,Map.of("lat",40.7,"lng",-73.9,"etaMinutes",5),404);
  call("PUT","/api/trips/"+id+"/location",driver,Map.of("lat",999,"lng",-73.9,"etaMinutes",5),400);
 }
 @Test void cancellationAndReceiptAvailability()throws Exception{
  JsonNode t=book();long id=t.get("id").asLong();call("GET","/api/trips/"+id+"/receipt",passenger,null,409);
  call("PUT","/api/trips/"+id+"/status",passenger,Map.of("status","CANCELLED","version",0),200);
  call("PUT","/api/trips/"+id+"/assignment",dispatch,Map.of("driverId",driverId,"version",1),409);
 }
 @Test void enRouteRideCannotBeReassigned()throws Exception{
  JsonNode trip=state(state(assign(book()),"ACCEPTED"),"EN_ROUTE");
  long other=call("GET","/api/auth/me",driver2,null,200).get("id").asLong();
  call("PUT","/api/trips/"+trip.get("id")+"/assignment",dispatch,Map.of("driverId",other,"version",trip.get("version").asInt()),409);
 }
 @Test void releasingOneSharedRideLeavesTheOtherDriveable()throws Exception{
  var booking=booking();booking.put("rideType","SHARED");
  long first=call("POST","/api/trips",passenger,booking,200).get("id").asLong();
  booking.put("requestKey",UUID.randomUUID().toString());
  long second=call("POST","/api/trips",passenger,booking,200).get("id").asLong();
  call("POST","/api/shared-rides",dispatch,Map.of("driverId",driverId,"tripIds",List.of(first,second)),200);
  state(call("GET","/api/trips/"+first,driver,null,200),"REQUESTED");
  assertThat(call("GET","/api/trips/"+first,dispatch,null,200).get("sharedGroupId").isNull()).isTrue();
  var attention=call("GET","/api/trips/queue?status=attention",dispatch,null,200);
  assertThat(attention.path("attentionReasons").path(String.valueOf(first)).asText()).contains("released");
  var remaining=state(call("GET","/api/trips/"+second,driver,null,200),"ACCEPTED");
  state(remaining,"EN_ROUTE");
  assertThat(call("GET","/api/trips/"+second+"/shared-itinerary",driver,null,200).size()).isEqualTo(2);
 }
 @Test void sharedPreviewIsReadOnlyAndDetourCapIsEnforced()throws Exception {
  var body=booking();body.put("rideType","SHARED");
  long first=call("POST","/api/trips",passenger,body,200).path("id").asLong();
  body.put("requestKey",UUID.randomUUID().toString());
  long second=call("POST","/api/trips",passenger,body,200).path("id").asLong();
  var group=Map.of("driverId",driverId,"tripIds",List.of(first,second),"maxDetourMinutes",0);
  var preview=call("POST","/api/shared-rides/preview",dispatch,group,200);
  assertThat(preview.path("riders").size()).isEqualTo(2);
  assertThat(preview.path("allowed").asBoolean()).isFalse();
  assertThat(call("GET","/api/trips/"+first,dispatch,null,200).path("status").asText()).isEqualTo("REQUESTED");
  call("POST","/api/shared-rides",dispatch,group,409);
 }
 @Test void tripIssueCanBeAssignedAndResolved()throws Exception {
  JsonNode t=book();String path="/api/trips/"+t.path("id")+"/reports";
  var body=Map.of("category","LOST_ITEM","description","Blue suitcase","requestKey",UUID.randomUUID().toString());
  call("POST",path,driver2,body,404);
  call("POST",path,passenger,body,409);
  t=assign(t);
  for(String step:List.of("ACCEPTED","EN_ROUTE","ARRIVING","BOARDING")){
   t=state(t,step);call("POST",path,passenger,body,409);
  }
  t=state(t,"IN_TRANSIT");
  long id=call("POST",path,passenger,body,200).path("id").asLong();
  state(t,"COMPLETED");
  assertThat(call("POST",path,passenger,body,200).path("id").asLong()).isEqualTo(id);
  call("GET","/api/reports",passenger,null,403);
  long assignee=call("GET","/api/auth/me",dispatch,null,200).path("id").asLong();
  call("PUT","/api/reports/"+id,dispatch,Map.of("assigneeId",assignee,"version",0),200);
  call("PUT","/api/reports/"+id,dispatch,Map.of("assigneeId",assignee,"resolution","Returned to passenger","version",1),200);
  var record=call("GET",path,passenger,null,200).get(0);
  assertThat(record.path("resolution").asText()).isEqualTo("Returned to passenger");
  assertThat(call("GET","/api/reports?resolved=true",dispatch,null,200).path("content").get(0).path("id").asLong()).isEqualTo(id);
 }
 @Test void fareBalanceFollowsRouteChangesAndConfirmedRefunds()throws Exception {
  var trip=book();long id=trip.path("id").asLong();String path="/api/trips/"+id;
  long paid=trip.path("fareXof").asLong()+100;
  var entry=new HashMap<String,Object>(Map.of("kind","PAYMENT","provider","WAVE","reference","balance-test","amountXof",paid,"status","CONFIRMED"));
  call("POST",path+"/transactions",dispatch,entry,200);
  assertThat(call("GET",path,passenger,null,200).path("balanceXof").asLong()).isEqualTo(-100);
  entry.put("kind","REFUND");entry.put("amountXof",100);entry.put("status","PENDING");
  call("POST",path+"/transactions",dispatch,entry,200);
  assertThat(call("GET",path,dispatch,null,200).path("balanceXof").asLong()).isEqualTo(-100);
  assertThat(call("GET","/api/trips/queue?status=attention",dispatch,null,200).path("attentionReasons").path(String.valueOf(id)).asText()).contains("refund");
  entry.put("status","CONFIRMED");call("POST",path+"/transactions",dispatch,entry,200);
  var edited=call("PUT",path+"/route",passenger,Map.of("pickupId",4,"viaId",6,"destinationId",2,"notes","","version",trip.path("version").asInt()),200);
  assertThat(edited.path("balanceXof").asLong()).isEqualTo(edited.path("fareXof").asLong()-paid+100);
 }
 @Test void fullVehicleDropsOffBeforeSecondPickup()throws Exception {
  var b=booking();b.put("rideType","SHARED");b.put("passengers",6);
  long first=call("POST","/api/trips",passenger,b,200).get("id").asLong();
  b.put("requestKey",UUID.randomUUID().toString());
  long second=call("POST","/api/trips",passenger,b,200).get("id").asLong();
  var itinerary=call("POST","/api/shared-rides",dispatch,Map.of("driverId",driverId,"tripIds",List.of(first,second)),200).get("itinerary");
  assertThat(itinerary.get(1).get("type").asText()).isEqualTo("DROPOFF");
  assertThat(itinerary.get(2).get("type").asText()).isEqualTo("PICKUP");
  var a=state(call("GET","/api/trips/"+first,driver,null,200),"ACCEPTED");
  var other=state(call("GET","/api/trips/"+second,driver,null,200),"ACCEPTED");
  for(String step:List.of("EN_ROUTE","ARRIVING","BOARDING","IN_TRANSIT"))a=state(a,step);
  call("PUT","/api/trips/"+second+"/status",driver,Map.of("status","EN_ROUTE","version",other.get("version").asInt()),409);
  state(a,"COMPLETED");state(other,"EN_ROUTE");
 }
 @Test void destinationEditPreservesConfirmedStop()throws Exception{
  JsonNode t=assign(book());String path="/api/trips/"+t.get("id")+"/route";
  t=call("PUT",path,dispatch,Map.of("pickupId",4,"viaId",6,"destinationId",1,"notes","","version",t.get("version").asInt()),200);
  for(String status:List.of("ACCEPTED","EN_ROUTE","ARRIVING","BOARDING","IN_TRANSIT","ARRIVED_AT_STOP","CONFIRM_STOP")) t=state(t,status);
  var change=Map.of("pickupId",4,"viaId",6,"destinationId",2,"notes","","version",t.get("version").asInt());
  var preview=call("POST",path+"/preview",passenger,change,200);
  t=call("PUT",path,passenger,change,200);
  assertThat(t.get("viaCompleted").asBoolean()).isTrue();
  assertThat(t.get("fareCents")).isEqualTo(preview.get("usdCents"));state(t,"COMPLETED");
 }
 @Test void providerReferencesAreIdempotentAndRefundsCannotExceedCollections()throws Exception {
  String path="/api/trips/"+book().get("id")+"/transactions";
  var entry=new HashMap<String,Object>(Map.of("kind","PAYMENT","provider","WAVE","reference","test-payment","amountXof",500,"status","CONFIRMED"));
  call("POST",path,passenger,entry,403);
  call("POST",path,dispatch,entry,200);call("POST",path,dispatch,entry,200);
  entry.put("kind","REFUND");entry.put("status","PENDING");entry.put("reference","test-refund");entry.put("amountXof",1);
  call("POST",path,dispatch,entry,409);
  entry.put("reference","test-payment");entry.put("amountXof",501);
  call("POST",path,dispatch,entry,409);
  entry.put("amountXof",500);call("POST",path,dispatch,entry,200);
  entry.put("status","CONFIRMED");call("POST",path,dispatch,entry,200);
  assertThat(call("GET",path,passenger,null,200).size()).isEqualTo(2);
 }
 @Test void partialRefundsKeepOriginalReceiptAndDistinctRetryKeys()throws Exception{
  String path="/api/trips/"+book().path("id").asLong()+"/transactions";
  var entry=new HashMap<String,Object>(Map.of("kind","PAYMENT","provider","WAVE","reference","receipt-1","amountXof",500,"status","CONFIRMED"));
  call("POST",path,dispatch,entry,200);
  entry.put("paymentId",call("GET",path,dispatch,null,200).get(0).path("id").asLong());
  entry.put("kind","REFUND");entry.put("amountXof",200);entry.put("status","PENDING");
  String key=UUID.randomUUID().toString();entry.put("refundKey",key);
  call("POST",path,dispatch,entry,200);call("POST",path,dispatch,entry,200);
  var refund=call("GET",path,dispatch,null,200).get(0);
  assertThat(refund.path("refundKey").asText()).isEqualTo(key);
  assertThat(refund.path("reference").asText()).isEqualTo("receipt-1");
  entry.put("status","CONFIRMED");call("POST",path,dispatch,entry,200);
  entry.put("refundKey",UUID.randomUUID().toString());entry.put("amountXof",301);call("POST",path,dispatch,entry,409);
  entry.put("amountXof",300);call("POST",path,dispatch,entry,200);
  assertThat(call("GET",path,dispatch,null,200).size()).isEqualTo(3);
 }
 @Test void confirmedPeriodSettlementRecordsMethodAndExactAmount()throws Exception {
  JsonNode t=assign(book());for(String status:List.of("ACCEPTED","EN_ROUTE","ARRIVING","BOARDING","IN_TRANSIT","COMPLETED"))t=state(t,status);
  var today=java.time.LocalDate.ofInstant(Instant.parse(t.get("pickupAt").asText()),java.time.ZoneOffset.UTC);
  String period="driverId="+driverId+"&from="+today+"&to="+today;
  var preview=call("GET","/api/earnings/payouts/preview?"+period,dispatch,null,200);
  assertThat(preview.get("rides").asInt()).isEqualTo(1);
  var payout=Map.of("driverId",driverId,"from",today.toString(),"to",today.toString(),"amount",3000,"method","Wave","currency","XOF","settlementKey",preview.get("key").asText());
  var payment=call("POST","/api/earnings/payouts",dispatch,payout,200);
  assertThat(db.queryForObject("SELECT method FROM driver_payouts WHERE id=?",String.class,payment.get("id").asLong())).isEqualTo("Wave");
  call("POST","/api/earnings/payouts",dispatch,payout,409);
 }
 @Test void pushKeyAndSubscriptionValidation()throws Exception{
  assertThat(call("GET","/api/push/key",passenger,null,200).get("publicKey").asText()).hasSizeGreaterThan(60);
  call("POST","/api/push/subscribe",passenger,Map.of("endpoint","https://127.0.0.1/admin","keys",Map.of("p256dh","invalid","auth","invalid")),400);
  assertThatThrownBy(()->Push.validateEndpoint("https://fcm.googleapis.com.evil.test/push")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
 }
 @Test void dispatcherCanAssignAndUnassignDriverVehicles()throws Exception{
  JsonNode vehicle=call("POST","/api/vehicles",dispatch,Map.of("year",2024,"make","Toyota","model","Hiace","color","White","doors","4 doors","seatbelts",12,"wheelchairRamp",false),200);
  long vehicleId=vehicle.get("id").asLong();
  JsonNode assigned=call("POST","/api/vehicles/"+vehicleId+"/assignDriver/"+driverId,dispatch,null,200);
  assertThat(assigned.get("driverId").asLong()).isEqualTo(driverId);
  JsonNode drivers=call("GET","/api/drivers",dispatch,null,200);
  assertThat(drivers.findValue("vehicleId").asLong()).isEqualTo(vehicleId);
  JsonNode cleared=call("DELETE","/api/vehicles/"+vehicleId+"/driver",dispatch,null,200);
  assertThat(cleared.get("driverId").isNull()).isTrue();
 }
}
