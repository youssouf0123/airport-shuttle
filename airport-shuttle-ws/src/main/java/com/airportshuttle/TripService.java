package com.airportshuttle;

import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Value;
import static com.airportshuttle.Auth.*;

@Service
public class TripService {
	public record Location(long id, String name, String detail, double lat, double lng, boolean airport) {
	}

	public record Trip(long id, long passengerId, String passengerName, Long driverId, Long sharedGroupId, String driverName,
			String vehicle, Location pickup, Location destination, Location via, String flight, Instant pickupAt,
			int passengers, int bags, String notes, String dispatchNotes, String status, String rideType, int fareCents, Double distanceKm, int fareRateCentsPerKm,
			double usdToXof, long fareXof, int version,
			Double driverLat, Double driverLng, Instant locationAt, Integer etaMinutes, String passengerPhone,
			Instant arrivedAt, Integer waitSeconds, String cancellationReason,
			Instant noShowAvailableAt,
			String driverPhone, String driverEmail, Instant createdAt,
			Instant updatedAt) {
	}

	public record AssignmentOption(long driverId, String driverName, String vehicle, boolean available,
			boolean capacityAvailable, int vehicleCapacity, int passengersNeeded,
			int conflictCount, Instant nextConflictAt) {}

	public record HistoryTrip(Trip trip, String passengerEmail, String passengerPhone, String driverEmail, String driverPhone, String driverAddress, Integer ratingScore, String ratingComment) {}
	public record HistoryPage(List<HistoryTrip> content, int page, int size, long totalElements, int totalPages) {}

	public record Booking(@Min(1) long pickupId, @Min(1) long destinationId, @NotBlank @Size(max = 20) String flight,
			@NotNull Instant pickupAt, @Min(1) @Max(8) int passengers, @Min(0) @Max(12) int bags,
			@NotNull @Size(max = 500) String notes, String rideType, @NotBlank @Size(max = 80) String requestKey) {
	}

	public record Assign(@Min(1) long driverId, @Min(0) int version) {
	}

	public record Status(@NotBlank String status, @Min(0) int version) {
	}

	public record Route(@Min(1) long pickupId, @Min(1) long destinationId, Long viaId,
			@NotNull @Size(max = 500) String notes, @Min(0) int version) {
	}

	public record Position(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
			@NotNull @DecimalMin("-180") @DecimalMax("180") Double lng, @Min(0) @Max(240) Integer etaMinutes) {
	}

	private final JdbcTemplate db;
	private final FareService fares;
	private final TextMessageService textMessages;
	private final AtomicReference<Map<Long, Location>> locationCache = new AtomicReference<>();
	@Value("${shuttle.wait.grace-minutes:10}")
	private int waitGraceMinutes;
	private static final Set<String> TERMINAL = Set.of("COMPLETED", "CANCELLED");
	private static final Map<String, String> NEXT = Map.of("ASSIGNED", "ACCEPTED", "ACCEPTED", "EN_ROUTE", "EN_ROUTE",
			"ARRIVING", "ARRIVING", "BOARDING", "BOARDING", "IN_TRANSIT", "IN_TRANSIT", "COMPLETED");

	public TripService(JdbcTemplate db, FareService fares, TextMessageService textMessages) {
		this.db = db;
		this.fares = fares;
		this.textMessages=textMessages;
	}

	public List<Location> locations() {
		return db.query("SELECT * FROM locations ORDER BY id",
				(r, n) -> new Location(r.getLong("id"), r.getString("name"), r.getString("detail"), r.getDouble("lat"),
						r.getDouble("lng"), r.getBoolean("airport")));
	}

	public void invalidateLocationCache() { locationCache.set(null); }
	private Map<Long, Location> locationMap() {
		Map<Long, Location> cached = locationCache.get();
		if (cached != null) return cached;
		Map<Long, Location> loaded = new HashMap<>();
		for (Location item : locations()) loaded.put(item.id(), item);
		locationCache.compareAndSet(null, Map.copyOf(loaded));
		return locationCache.get();
	}

	private Location location(long id) {
		return Optional.ofNullable(locationMap().get(id))
				.orElseThrow(() -> error(400, "Choose a valid pickup and destination."));
	}

	private RowMapper<Trip> mapper(boolean includePassengerPhone, boolean includeDriverContact) {
		Map<Long, Location> places = locationMap();
		return (r, n) -> map(r, places, includePassengerPhone, includeDriverContact);
	}

	private Trip map(ResultSet r, Map<Long, Location> places, boolean includePassengerPhone, boolean includeDriverContact) throws SQLException {
		Number distance = (Number) r.getObject("distance_km");
		return new Trip(r.getLong("id"), r.getLong("passenger_id"), r.getString("passenger_name"),
				(Long) r.getObject("driver_id"), (Long) r.getObject("shared_group_id"), r.getString("driver_name"), r.getString("vehicle"),
				places.get(r.getLong("pickup_id")), places.get(r.getLong("destination_id")),
				r.getObject("via_id") == null ? null : places.get(r.getLong("via_id")), r.getString("flight"),
				r.getTimestamp("pickup_at").toInstant(), r.getInt("passengers"), r.getInt("bags"), r.getString("notes"),
				r.getString("dispatch_notes"), r.getString("status"), r.getString("ride_type"), r.getInt("fare_cents"),
				distance == null ? null : distance.doubleValue(), r.getInt("fare_rate_cents_per_km"), r.getDouble("usd_xof_rate"), r.getLong("fare_xof"), r.getInt("version"),
				(Double) r.getObject("driver_lat"), (Double) r.getObject("driver_lng"),
				r.getTimestamp("location_at") == null ? null : r.getTimestamp("location_at").toInstant(),
				(Integer) r.getObject("eta_minutes"), includePassengerPhone ? r.getString("passenger_phone") : null,
				r.getTimestamp("arrived_at") == null ? null : r.getTimestamp("arrived_at").toInstant(),
				(Integer) r.getObject("wait_seconds"), r.getString("cancellation_reason"),
				r.getTimestamp("arrived_at") == null ? null : r.getTimestamp("arrived_at").toInstant().plus(Duration.ofMinutes(Math.max(1, waitGraceMinutes))),
				includeDriverContact ? r.getString("driver_phone") : null,
				includeDriverContact ? r.getString("driver_email") : null,
				r.getTimestamp("created_at").toInstant(),
				r.getTimestamp("updated_at").toInstant());
	}

	private static final String SELECT = "SELECT t.*,p.name passenger_name,p.phone passenger_phone,d.name driver_name,d.vehicle,d.phone driver_phone,d.email driver_email FROM trips t JOIN users p ON p.id=t.passenger_id LEFT JOIN users d ON d.id=t.driver_id ";

	public List<Trip> list(User u) {
		return switch (u.role()) {
		case "PASSENGER" -> db.query(SELECT + "WHERE t.passenger_id=? AND t.status NOT IN ('COMPLETED','CANCELLED') ORDER BY t.pickup_at DESC", mapper(false, true), u.id());
		case "DRIVER" -> db.query(SELECT + "WHERE t.driver_id=? AND t.status NOT IN ('COMPLETED','CANCELLED') ORDER BY t.pickup_at", mapper(true, false), u.id());
		default -> db.query(SELECT + "WHERE t.status NOT IN ('COMPLETED','CANCELLED') OR (t.status='COMPLETED' AND DATE(t.updated_at)=CURRENT_DATE) ORDER BY t.pickup_at", mapper(false, false));
		};
	}

	public HistoryPage dispatcherHistory(User user, String party, String search, String status,
			LocalDate from, LocalDate to, int page, int size) {
		role(user, "DISPATCHER");
		if (!Set.of("DRIVER", "PASSENGER").contains(party))
			throw error(400, "Choose a driver or passenger history.");
		return history(party, null, null, search, status, from, to, page, size);
	}

	public HistoryPage driverHistory(User user, String search, String status, LocalDate from, LocalDate to, int page, int size) {
		role(user, "DRIVER");
		return history("DRIVER_SELF", user.id(), null, search, status, from, to, page, size);
	}

	public HistoryPage passengerHistory(User user, String search, String status,
			LocalDate from, LocalDate to, int page, int size) {
		role(user, "PASSENGER");
		return history("PASSENGER_SELF", null, user.id(), search, status, from, to, page, size);
	}

	private HistoryPage history(String party, Long driverId, Long passengerId, String search, String status,
			LocalDate from, LocalDate to, int requestedPage, int requestedSize) {
		int page = Math.max(0, requestedPage);
		int size = Set.of(5, 10, 20).contains(requestedSize) ? requestedSize : 5;
		String tripStatus = status == null || status.isBlank() ? "COMPLETED" : status.toUpperCase(Locale.ROOT);
		if (!Set.of("COMPLETED", "CANCELLED", "ALL").contains(tripStatus))
			throw error(400, "Choose completed, cancelled, or all trips.");
		if (from != null && to != null && from.isAfter(to))
			throw error(400, "The start date must be on or before the end date.");

		StringBuilder where = new StringBuilder(" WHERE t.status IN ('COMPLETED','CANCELLED')");
		List<Object> args = new ArrayList<>();
		if (!tripStatus.equals("ALL")) {
			where.append(" AND t.status=?");
			args.add(tripStatus);
		}
		if (party != null) {
			where.append(party.equals("DRIVER") ? " AND t.driver_id IS NOT NULL" : "");
			if (party.equals("PASSENGER")) where.append(" AND t.passenger_id IS NOT NULL");
		}
		if (driverId != null) {
			where.append(" AND t.driver_id=?");
			args.add(driverId);
		}
		if (passengerId != null) {
			where.append(" AND t.passenger_id=?");
			args.add(passengerId);
		}
		if (from != null) {
			where.append(" AND t.pickup_at>=?");
			args.add(Timestamp.valueOf(from.atStartOfDay()));
		}
		if (to != null) {
			where.append(" AND t.pickup_at<?");
			args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
		}
		String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
		if (!q.isEmpty()) {
			boolean searchDriver = party.equals("DRIVER") || party.equals("PASSENGER_SELF");
			String contactSearch = searchDriver
					? "LOWER(COALESCE(d.name,'')) LIKE ? OR LOWER(COALESCE(d.phone,'')) LIKE ? OR LOWER(COALESCE(d.email,'')) LIKE ?"
					: "LOWER(COALESCE(p.name,'')) LIKE ? OR LOWER(COALESCE(p.phone,'')) LIKE ? OR LOWER(COALESCE(p.email,'')) LIKE ?";
			where.append(" AND (" + contactSearch + " OR LOWER(COALESCE(pl.name,'')) LIKE ? OR LOWER(COALESCE(dl.name,'')) LIKE ? OR LOWER(COALESCE(t.flight,'')) LIKE ? OR CAST(t.id AS CHAR) LIKE ?)");
			String like = "%" + q + "%";
			args.add(like); args.add(like); args.add(like); args.add(like); args.add(like); args.add(like); args.add(like);
		}
		String fromSql = " FROM trips t JOIN users p ON p.id=t.passenger_id LEFT JOIN users d ON d.id=t.driver_id JOIN locations pl ON pl.id=t.pickup_id JOIN locations dl ON dl.id=t.destination_id LEFT JOIN trip_ratings rt ON rt.trip_id=t.id" + where;
		long total = db.queryForObject("SELECT COUNT(*)" + fromSql, Long.class, args.toArray());
		long offset = (long) page * size;
		List<Object> pageArgs = new ArrayList<>(args);
		pageArgs.add(size); pageArgs.add(offset);
		var tripMapper = mapper(false, false);
		List<HistoryTrip> content = db.query("SELECT t.*,p.name passenger_name,d.name driver_name,d.vehicle,p.email passenger_email,p.phone passenger_phone,d.email driver_email,d.phone driver_phone,d.address driver_address,rt.score rating_score,rt.comment rating_comment" + fromSql + " ORDER BY t.pickup_at DESC,t.id DESC LIMIT ? OFFSET ?",
				(r, n) -> new HistoryTrip(tripMapper.mapRow(r, n), party.equals("DRIVER_SELF") ? null : r.getString("passenger_email"), party.equals("DRIVER_SELF") ? null : r.getString("passenger_phone"), party.equals("PASSENGER_SELF") ? null : r.getString("driver_email"), party.equals("PASSENGER_SELF") ? null : r.getString("driver_phone"), party.endsWith("SELF") ? null : r.getString("driver_address"), (Integer) r.getObject("rating_score"), party.equals("DRIVER_SELF") ? null : r.getString("rating_comment")), pageArgs.toArray());
		return new HistoryPage(content, page, size, total, (int) Math.min(Integer.MAX_VALUE, (total + size - 1) / size));
	}

	public Trip get(long id, User u) {
		var rows = db.query(SELECT + "WHERE t.id=?", mapper(u.role().equals("DRIVER"), u.role().equals("PASSENGER")), id);
		if (rows.isEmpty())
			throw error(404, "Trip not found.");
		Trip t = rows.get(0);
		if (u.role().equals("PASSENGER") && u.id() != t.passengerId()
				|| u.role().equals("DRIVER") && !Objects.equals(t.driverId(), u.id()))
			throw error(404, "Trip not found.");
		return t;
	}

	private Trip lock(long id, User u, int version) {
		db.queryForList("SELECT id FROM trips WHERE id=? FOR UPDATE", id);
		Trip t = get(id, u);
		if (t.version() != version)
			throw error(409, "This trip changed. Refresh and try again.");
		return t;
	}

	private void event(long id, User u, String status, String detail) {
		db.update("INSERT INTO trip_events(trip_id,actor_id,status,detail) VALUES(?,?,?,?)", id, u.id(), status,
				detail);
	}

	private void routeValid(long p, long d, Long via) {
		Location pickup = location(p), destination = location(d);
		if (p == d)
			throw error(400, "Pickup and destination must be different locations.");
		if (via != null) {
			location(via);
			if (via == p || via == d)
				throw error(400, "The extra stop must differ from pickup and destination.");
		}
	}

	public FareService.Quote fareQuote(User user, long pickupId, long destinationId, String requestedRideType) {
		role(user, "PASSENGER");
		routeValid(pickupId, destinationId, null);
		return fares.quote(location(pickupId), location(destinationId), null, normalizeRideType(requestedRideType));
	}

	private String normalizeRideType(String rideType) {
		String value = rideType == null || rideType.isBlank() ? "REGULAR" : rideType.toUpperCase(Locale.ROOT);
		if (!Set.of("REGULAR", "SHARED").contains(value)) throw error(400, "Choose a valid ride type.");
		return value;
	}

	public FareService.RoadRoute route(List<double[]> points) { return fares.route(points); }

	private void notifyPassenger(long tripId, long passengerId, String kind, String message) {
		int inserted=db.update("INSERT IGNORE INTO notifications(user_id,trip_id,kind,message) VALUES(?,?,?,?)",
				passengerId, tripId, kind, message);
		if(inserted>0){List<String> recipients=db.query("SELECT u.phone FROM users u JOIN notification_preferences p ON p.user_id=u.id WHERE u.id=? AND p.sms_enabled=true",(rs,n)->rs.getString(1),passengerId);if(!recipients.isEmpty())textMessages.send(recipients.get(0),"Airport Shuttle: "+message+" (Ride AS-"+tripId+")");}
	}

	@Transactional
	public Trip book(User u, Booking b) {
		role(u, "PASSENGER");
		// Serialize same-passenger retries before checking the idempotency key.
		db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", u.id());
		var existing = db.queryForList("SELECT id FROM trips WHERE passenger_id=? AND request_key=?", u.id(),
				b.requestKey());
		if (!existing.isEmpty())
			return get(((Number) existing.get(0).get("id")).longValue(), u);
		routeValid(b.pickupId(), b.destinationId(), null);
		String rideType = normalizeRideType(b.rideType());
		FareService.Quote quote = fares.quote(location(b.pickupId()), location(b.destinationId()), null, rideType);
		if (b.pickupAt().isBefore(Instant.now().plusSeconds(60))
				|| b.pickupAt().isAfter(Instant.now().plus(Duration.ofDays(180))))
			throw error(400, "Pickup must be at least a minute from now and within 180 days.");
		db.update(
			"INSERT INTO trips(passenger_id,pickup_id,destination_id,flight,pickup_at,passengers,bags,notes,ride_type,fare_cents,distance_km,fare_rate_cents_per_km,usd_xof_rate,usd_xof_rate_at,fare_xof,request_key) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
				u.id(), b.pickupId(), b.destinationId(), b.flight().trim().toUpperCase(Locale.ROOT),
				Timestamp.from(b.pickupAt()), b.passengers(), b.bags(), b.notes(), rideType, quote.usdCents(), quote.distanceKm(), quote.ratePerKmCents(),
				quote.usdToXof(), quote.rateFetchedAt() == null ? null : Timestamp.from(quote.rateFetchedAt()), quote.xofAmount(),
				b.requestKey());
		long id = db.queryForObject("SELECT id FROM trips WHERE passenger_id=? AND request_key=?", Long.class, u.id(),
				b.requestKey());
		event(id, u, "REQUESTED", "Ride requested");
		return get(id, u);
	}

	@Transactional
	public List<Trip> bookSeries(User user, List<Booking> bookings, String kind, String frequency) {
		role(user, "PASSENGER");
		if (bookings == null || bookings.isEmpty() || bookings.size() > 30)
			throw error(400, "A booking series must contain between 1 and 30 rides.");
		if (!Set.of("SINGLE", "ROUND_TRIP", "RECURRING").contains(kind))
			throw error(400, "Choose a valid booking type.");
		if (kind.equals("ROUND_TRIP") && bookings.size() != 2)
			throw error(400, "A round trip must have an outbound and return ride.");
		if (kind.equals("RECURRING") && !Set.of("DAILY", "WEEKLY").contains(frequency))
			throw error(400, "Choose daily or weekly recurrence.");
		if (!kind.equals("RECURRING") && !frequency.equals("NONE"))
			throw error(400, "Only recurring bookings can use a repeat frequency.");
		db.update("INSERT INTO trip_series(passenger_id,kind,frequency) VALUES(?,?,?)", user.id(), kind, frequency);
		long seriesId = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		List<Trip> result = new ArrayList<>();
		for (Booking booking : bookings) {
			Trip trip = book(user, booking);
			db.update("UPDATE trips SET series_id=? WHERE id=? AND passenger_id=?", seriesId, trip.id(), user.id());
			result.add(trip);
		}
		return result;
	}

	@Transactional
	public Map<String, Object> createSharedGroup(User dispatcher, List<Long> tripIds, long driverId) {
		role(dispatcher, "DISPATCHER");
		if (tripIds == null || tripIds.size() < 2 || tripIds.size() > 8 || new HashSet<>(tripIds).size() != tripIds.size())
			throw error(400, "Select between 2 and 8 distinct rides to group.");
		String marks = String.join(",", Collections.nCopies(tripIds.size(), "?"));
		List<Map<String,Object>> rides = db.queryForList("SELECT t.id,t.passenger_id,p.name AS passenger_name,t.pickup_id,t.destination_id,t.pickup_at,t.passengers,t.bags,t.status,t.driver_id FROM trips t JOIN users p ON p.id=t.passenger_id WHERE t.id IN ("+marks+") ORDER BY t.id FOR UPDATE", tripIds.toArray());
		if (rides.size() != tripIds.size() || rides.stream().anyMatch(t -> !"REQUESTED".equals(t.get("status")) || t.get("driver_id") != null))
			throw error(409, "Only unassigned rides can be grouped.");
		int seats=0,bags=0; Instant earliest=Instant.MAX,latest=Instant.MIN;
		for(Map<String,Object> ride:rides){
			Instant time=((Timestamp)ride.get("pickup_at")).toInstant();earliest=time.isBefore(earliest)?time:earliest;latest=time.isAfter(latest)?time:latest;
			seats+=((Number)ride.get("passengers")).intValue();bags+=((Number)ride.get("bags")).intValue();
		}
		rides.sort(Comparator.comparing(ride->(Timestamp)ride.get("pickup_at")));
		if(!sharedRouteCompatible(rides)) throw error(409,"Pickups must be near one another and drop-offs in the same area, or a later pickup must lie along the way to an earlier rider's destination.");
		if(Duration.between(earliest,latest).toMinutes()>60) throw error(409,"Grouped rides must be scheduled within 60 minutes of each other.");
		Map<String,Object> driver=db.query("SELECT seats,luggage_capacity FROM users WHERE id=? AND role='DRIVER' AND active=true AND blocked=false FOR UPDATE",(rs,n)->Map.<String,Object>of("seats",rs.getInt(1),"bags",rs.getInt(2)),driverId).stream().findFirst().orElseThrow(()->error(404,"Available driver not found."));
		if(seats>((Number)driver.get("seats")).intValue() || bags>((Number)driver.get("bags")).intValue()) throw error(409,"The selected vehicle does not have enough passenger or luggage capacity for these rides.");
		int conflicts=db.queryForObject("SELECT COUNT(*) FROM trips WHERE driver_id=? AND status NOT IN ('COMPLETED','CANCELLED') AND pickup_at>=? AND pickup_at<? AND id NOT IN ("+marks+")",Integer.class,buildArgs(driverId,Timestamp.from(earliest.minus(Duration.ofMinutes(90))),Timestamp.from(latest.plus(Duration.ofMinutes(90))),tripIds));
		if(conflicts>0) throw error(409,"The driver has another ride within the 90-minute scheduling window.");
		db.update("INSERT INTO shared_ride_groups(dispatcher_id,driver_id) VALUES(?,?)",dispatcher.id(),driverId);
		long groupId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
		List<Map<String,Object>> itinerary=new ArrayList<>();int sequence=1;
		for(Map<String,Object> ride:rides){long id=((Number)ride.get("id")).longValue();Location stop=location(((Number)ride.get("pickup_id")).longValue());db.update("INSERT INTO shared_ride_stops(group_id,sequence_no,trip_id,stop_type,location_id) VALUES(?,?,?,'PICKUP',?)",groupId,sequence++,id,stop.id());itinerary.add(sharedStop(sequence-1,id,"PICKUP",stop,ride));}
		List<Map<String,Object>> remaining=new ArrayList<>(rides);Location current=location(((Number)rides.get(rides.size()-1).get("pickup_id")).longValue());
		while(!remaining.isEmpty()){
			Location currentStop=current;
			Map<String,Object> next=remaining.stream().min(Comparator.comparingDouble(ride->distanceKm(currentStop,location(((Number)ride.get("destination_id")).longValue())))).orElseThrow();
			remaining.remove(next);long id=((Number)next.get("id")).longValue();Location stop=location(((Number)next.get("destination_id")).longValue());db.update("INSERT INTO shared_ride_stops(group_id,sequence_no,trip_id,stop_type,location_id) VALUES(?,?,?,'DROPOFF',?)",groupId,sequence++,id,stop.id());itinerary.add(sharedStop(sequence-1,id,"DROPOFF",stop,next));current=stop;
		}
		for(Map<String,Object> ride:rides){long id=((Number)ride.get("id")).longValue();db.update("UPDATE trips SET driver_id=?,shared_group_id=?,status='ASSIGNED',version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",driverId,groupId,id);db.update("INSERT INTO trip_events(trip_id,actor_id,status,detail) VALUES(?,?,'ASSIGNED','Assigned as part of a shared ride group')",id,dispatcher.id());long passenger=((Number)ride.get("passenger_id")).longValue();notifyPassenger(id,passenger,"SHARED_ASSIGNED_"+groupId,"A driver has been assigned to your shared shuttle ride.");}
		return Map.of("groupId",groupId,"driverId",driverId,"tripIds",tripIds,"passengers",seats,"bags",bags,"itinerary",itinerary);
	}

	private boolean sharedRouteCompatible(List<Map<String,Object>> rides){
		List<Location> pickups=rides.stream().map(ride->location(((Number)ride.get("pickup_id")).longValue())).toList();
		List<Location> dropoffs=rides.stream().map(ride->location(((Number)ride.get("destination_id")).longValue())).toList();
		boolean pickupCluster=true,dropoffCluster=true;
		for(int i=0;i<rides.size();i++)for(int j=i+1;j<rides.size();j++){
			if(distanceKm(pickups.get(i),pickups.get(j))>5.0)pickupCluster=false;
			if(distanceKm(dropoffs.get(i),dropoffs.get(j))>8.0)dropoffCluster=false;
		}
		if(pickupCluster&&dropoffCluster)return true;
		for(int i=0;i<rides.size()-1;i++)if(anyPickupOnRoute(pickups.subList(i+1,pickups.size()),pickups.get(i),dropoffs.get(i)))return true;
		return false;
	}

	private boolean anyPickupOnRoute(List<Location> laterPickups,Location start,Location end){
		try{
			FareService.RoadRoute route=fares.route(List.of(new double[]{start.lng(),start.lat()},new double[]{end.lng(),end.lat()}));
			if(route.coordinates().size()>1)for(Location pickup:laterPickups)if(nearPolyline(pickup,route.coordinates()))return true;
		}catch(RuntimeException ignored){/* Keep grouping available if the routing provider is temporarily unavailable. */}
		for(Location pickup:laterPickups)if(onStraightSegment(pickup,start,end))return true;
		return false;
	}
	private boolean nearPolyline(Location point,List<List<Double>> path){
		for(int i=1;i<path.size();i++)if(distanceToSegmentKm(point,path.get(i-1).get(1),path.get(i-1).get(0),path.get(i).get(1),path.get(i).get(0))<=2.0)return true;
		return false;
	}
	private boolean onStraightSegment(Location point,Location start,Location end){return distanceToSegmentKm(point,start.lat(),start.lng(),end.lat(),end.lng())<=2.0;}
	private double distanceToSegmentKm(Location point,double startLat,double startLng,double endLat,double endLng){
		double lat0=Math.toRadians((point.lat()+startLat+endLat)/3.0),scaleX=111.32*Math.cos(lat0),scaleY=111.32;
		double sx=startLng*scaleX,sy=startLat*scaleY,ex=endLng*scaleX,ey=endLat*scaleY,px=point.lng()*scaleX,py=point.lat()*scaleY;
		double dx=ex-sx,dy=ey-sy,length2=dx*dx+dy*dy;if(length2<.01)return distanceKm(point,new Location(-1,"","",startLat,startLng,false));
		double projection=((px-sx)*dx+(py-sy)*dy)/length2;if(projection<0||projection>1)return Double.POSITIVE_INFINITY;
		double closestX=sx+projection*dx,closestY=sy+projection*dy;
		return Math.hypot(px-closestX,py-closestY);
	}
	private double distanceKm(Location a,Location b){double lat1=Math.toRadians(a.lat()),lat2=Math.toRadians(b.lat()),dLat=lat2-lat1,dLng=Math.toRadians(b.lng()-a.lng());double h=Math.sin(dLat/2)*Math.sin(dLat/2)+Math.cos(lat1)*Math.cos(lat2)*Math.sin(dLng/2)*Math.sin(dLng/2);return 6371.0088*2*Math.atan2(Math.sqrt(h),Math.sqrt(1-h));}
	private Map<String,Object> sharedStop(long sequence,long tripId,String type,Location location,Map<String,Object> ride){return Map.of("sequence",sequence,"tripId",tripId,"type",type,"locationId",location.id(),"locationName",location.name(),"passengerName",String.valueOf(ride.get("passenger_name")));}

	public List<Map<String,Object>> sharedItinerary(long tripId,User user){
		Trip trip=get(tripId,user);if(trip.sharedGroupId()==null)throw error(404,"This ride is not part of a shared group.");
		return db.query("SELECT s.sequence_no AS sequence,s.trip_id AS tripId,s.stop_type AS type,s.location_id AS locationId,l.name AS locationName,p.name AS passengerName FROM shared_ride_stops s JOIN locations l ON l.id=s.location_id JOIN trips t ON t.id=s.trip_id JOIN users p ON p.id=t.passenger_id WHERE s.group_id=? ORDER BY s.sequence_no",(rs,n)->{Map<String,Object> stop=new LinkedHashMap<>();for(String col:List.of("sequence","tripId","type","locationId","locationName","passengerName"))stop.put(col,rs.getObject(col));return stop;},trip.sharedGroupId());
	}

	private Object[] buildArgs(long driverId, Timestamp from, Timestamp to, List<Long> ids) {
		List<Object> args=new ArrayList<>(List.of(driverId,from,to));args.addAll(ids);return args.toArray();
	}

	@Transactional
	public Trip assign(long id, User u, Assign a) {
		role(u, "DISPATCHER");
		Trip t = lock(id, u, a.version());
		if (!Set.of("REQUESTED", "ASSIGNED").contains(t.status()))
			throw error(409, "A ride cannot be reassigned after the driver accepts it. The driver must release it back to dispatch first.");
		var drivers = db.queryForList("SELECT u.*,v.seatbelts AS vehicle_capacity FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.id=? AND u.role='DRIVER' AND u.active=true FOR UPDATE",
				a.driverId());
		if (drivers.isEmpty())
			throw error(400, "Choose a driver.");
		var d = drivers.get(0);
		Object rawCapacity = d.get("vehicle_capacity");
		int vehicleCapacity = rawCapacity instanceof Number n ? n.intValue() : 0;
		if (vehicleCapacity < t.passengers())
			throw error(409, "This driver needs an active vehicle with at least " + t.passengers() + " seatbelts.");
		int conflicts = db.queryForObject(
				"SELECT COUNT(*) FROM trips WHERE driver_id=? AND id<>? AND status NOT IN ('COMPLETED','CANCELLED') AND ABS(TIMESTAMPDIFF(MINUTE,pickup_at,?))<90",
				Integer.class, a.driverId(), id, Timestamp.from(t.pickupAt()));
		if (conflicts > 0)
			throw error(409, "Driver has another trip within 90 minutes of this pickup.");
		db.update(
			"UPDATE trips SET driver_id=?,status='ASSIGNED',driver_lat=NULL,driver_lng=NULL,location_at=NULL,eta_minutes=NULL,arrived_at=NULL,wait_seconds=NULL,cancellation_reason=NULL,alert_generation=alert_generation+1,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				a.driverId(), id);
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		event(id, u, "ASSIGNED", "Assigned to " + d.get("name"));
		notifyPassenger(id, t.passengerId(), "ASSIGNED_" + (t.version()+1), "A driver has been assigned to your ride.");
		return get(id, u);
	}

	public List<AssignmentOption> assignmentOptions(long tripId, User user) {
		role(user, "DISPATCHER");
		Trip target = get(tripId, user);
		if (!Set.of("REQUESTED", "ASSIGNED").contains(target.status()))
			throw error(409, "Assignment options are available only before a driver accepts the ride.");
		return db.query("SELECT u.id,u.name,u.vehicle,v.seatbelts vehicle_capacity,COUNT(t.id) conflict_count,MIN(t.pickup_at) next_conflict "
				+ "FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true "
				+ "LEFT JOIN trips t ON t.driver_id=u.id AND t.id<>? "
				+ "AND t.status NOT IN ('COMPLETED','CANCELLED') AND ABS(TIMESTAMPDIFF(MINUTE,t.pickup_at,?))<90 "
				+ "WHERE u.role='DRIVER' AND u.active=true GROUP BY u.id,u.name,u.vehicle,v.seatbelts ORDER BY u.name",
				(r, n) -> {
					int conflicts = r.getInt("conflict_count");
					Timestamp next = r.getTimestamp("next_conflict");
					int capacity = r.getInt("vehicle_capacity");
					boolean hasVehicle = !r.wasNull() && capacity > 0;
					boolean capacityAvailable = hasVehicle && capacity >= target.passengers();
					return new AssignmentOption(r.getLong("id"), r.getString("name"), r.getString("vehicle"),
							conflicts == 0 && capacityAvailable, capacityAvailable, capacity, target.passengers(),
							conflicts, next == null ? null : next.toInstant());
				}, tripId, Timestamp.from(target.pickupAt()));
	}

	@Transactional
	public Trip status(long id, User u, Status s) {
		Trip t = lock(id, u, s.version());
		if (s.status().equals("CANCELLED")) {
			role(u, "PASSENGER", "DISPATCHER");
			if (TERMINAL.contains(t.status()) || Set.of("BOARDING", "IN_TRANSIT").contains(t.status()))
				throw error(409, "This trip can no longer be cancelled.");
		} else if (s.status().equals("REQUESTED")) {
			role(u, "DRIVER");
			if (!Set.of("ASSIGNED", "ACCEPTED").contains(t.status()) || !Objects.equals(t.driverId(), u.id()))
				throw error(409, "Only your pending or accepted assignment can be released.");
		} else {
			role(u, "DRIVER");
			if (!s.status().equals(NEXT.get(t.status())))
				throw error(409, "This status change is not allowed.");
			if (s.status().equals("EN_ROUTE")) {
				db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", u.id());
				if (db.queryForObject(
						"SELECT COUNT(*) FROM trips WHERE driver_id=? AND id<>? AND status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT')",
						Integer.class, u.id(), id) > 0)
					throw error(409, "Finish your active trip before starting another.");
			}
		}
		String cancellationReason = s.status().equals("CANCELLED")
				? (u.role().equals("PASSENGER") ? "PASSENGER_CANCELLED" : "DISPATCHER_CANCELLED") : null;
		db.update("UPDATE trips SET status=?,driver_id=?,arrived_at=CASE WHEN ?='ARRIVING' THEN COALESCE(arrived_at,CURRENT_TIMESTAMP) ELSE arrived_at END,"
				+ "wait_seconds=CASE WHEN ? IN ('BOARDING','CANCELLED') AND arrived_at IS NOT NULL THEN TIMESTAMPDIFF(SECOND,arrived_at,CURRENT_TIMESTAMP) ELSE wait_seconds END,"
				+ "cancellation_reason=COALESCE(?,cancellation_reason),version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				s.status(), s.status().equals("REQUESTED") ? null : t.driverId(), s.status(), s.status(), cancellationReason, id);
		if (s.status().equals("ARRIVING"))
			db.update("INSERT IGNORE INTO notifications(user_id,trip_id,kind,message) VALUES(?,?, 'DRIVER_ARRIVED',?)",
					t.passengerId(), id, "Your driver has arrived at " + t.pickup().name() + ". The wait timer has started.");
		if (TERMINAL.contains(s.status()))
			db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		if (s.status().equals("CANCELLED") && !u.role().equals("PASSENGER"))
			notifyPassenger(id, t.passengerId(), "CANCELLED_" + (t.version()+1), "Your ride was cancelled by dispatch.");
		else if (s.status().equals("REQUESTED"))
			notifyPassenger(id, t.passengerId(), "RELEASED_" + (t.version()+1), "Your driver released the ride. Dispatch will assign another driver.");
		else if (Set.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT", "COMPLETED").contains(s.status()))
			notifyPassenger(id, t.passengerId(), "STATUS_" + s.status() + "_" + (t.version()+1),
					switch (s.status()) {
						case "ACCEPTED" -> "Your driver accepted the ride.";
						case "EN_ROUTE" -> "Your driver is on the way to pickup.";
						case "BOARDING" -> "Boarding has started.";
						case "IN_TRANSIT" -> "Your ride is now underway.";
						case "COMPLETED" -> "Your ride is complete.";
						default -> "Your ride status changed to " + s.status().toLowerCase(Locale.ROOT) + ".";
					});
		String eventDetail = s.status().equals("REQUESTED")
				? (t.status().equals("ACCEPTED") ? "Driver released accepted ride back to dispatch" : "Driver declined assignment")
				: s.status().replace('_', ' ');
		event(id, u, s.status(), eventDetail);
		return s.status().equals("REQUESTED") ? null : get(id, u);
	}

	@Transactional
	public Trip reportNoShow(long id, User u, int version) {
		role(u, "DRIVER");
		Trip t = lock(id, u, version);
		if (!"ARRIVING".equals(t.status()) || !Objects.equals(t.driverId(), u.id()) || t.arrivedAt() == null)
			throw error(409, "A passenger no-show can be recorded only while you are waiting at pickup.");
		long waited = Math.max(0, Duration.between(t.arrivedAt(), Instant.now()).toSeconds());
		if (waited < Math.max(1, waitGraceMinutes) * 60L)
			throw error(409, "Wait at pickup for " + Math.max(1, waitGraceMinutes) + " minutes before reporting a no-show.");
		db.update("UPDATE trips SET status='CANCELLED',wait_seconds=?,cancellation_reason='PASSENGER_NO_SHOW',version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				Math.toIntExact(Math.min(waited, Integer.MAX_VALUE)), id);
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		event(id, u, "CANCELLED", "Passenger no-show after " + (waited / 60) + " minutes at pickup");
		notifyPassenger(id, t.passengerId(), "NO_SHOW_" + (t.version()+1), "The ride was closed after the passenger did not arrive.");
		return get(id, u);
	}

	@Transactional
	public Trip route(long id, User u, Route r) {
		if (!Set.of("DISPATCHER", "PASSENGER").contains(u.role())) throw error(403, "This account cannot modify ride routes.");
		Trip t = lock(id, u, r.version());
		boolean passengerEdit = u.role().equals("PASSENGER");
		if (passengerEdit && (!Objects.equals(t.passengerId(), u.id()) || !"REGULAR".equals(t.rideType())))
			throw error(403, "Only your Regular rides can be modified.");
		if (TERMINAL.contains(t.status()))
			throw error(409, "Completed or cancelled routes cannot be edited.");
		if (Set.of("BOARDING", "IN_TRANSIT").contains(t.status()) && r.pickupId() != t.pickup().id())
			throw error(409, "Pickup cannot change after boarding starts.");
		routeValid(r.pickupId(), r.destinationId(), r.viaId());
		FareService.Quote quote = fares.quote(location(r.pickupId()), location(r.destinationId()), r.viaId() == null ? null : location(r.viaId()), t.rideType());
		if (passengerEdit) {
			db.update("UPDATE trips SET pickup_id=?,destination_id=?,via_id=?,notes=?,fare_cents=?,distance_km=?,fare_rate_cents_per_km=?,usd_xof_rate=?,usd_xof_rate_at=?,fare_xof=?,eta_minutes=NULL,alert_generation=alert_generation+1,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				r.pickupId(), r.destinationId(), r.viaId(), r.notes(), quote.usdCents(), quote.distanceKm(), quote.ratePerKmCents(), quote.usdToXof(), quote.rateFetchedAt() == null ? null : Timestamp.from(quote.rateFetchedAt()), quote.xofAmount(), id);
		} else {
			db.update("UPDATE trips SET pickup_id=?,destination_id=?,via_id=?,dispatch_notes=?,fare_cents=?,distance_km=?,fare_rate_cents_per_km=?,usd_xof_rate=?,usd_xof_rate_at=?,fare_xof=?,eta_minutes=NULL,alert_generation=alert_generation+1,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				r.pickupId(), r.destinationId(), r.viaId(), r.notes(), quote.usdCents(), quote.distanceKm(), quote.ratePerKmCents(), quote.usdToXof(), quote.rateFetchedAt() == null ? null : Timestamp.from(quote.rateFetchedAt()), quote.xofAmount(), id);
		}
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		if (!passengerEdit) notifyPassenger(id, t.passengerId(), "ROUTE_CHANGED_" + (t.version()+1), "Dispatch updated your ride route.");
		event(id, u, t.status(),
				(passengerEdit ? "Passenger modified ride: " : "Route updated: ") + location(r.pickupId()).name() + " to " + location(r.destinationId()).name()
						+ (r.viaId() == null ? "" : " via " + location(r.viaId()).name())
						+ (r.notes().isBlank() ? "" : ". " + r.notes()));
		return get(id, u);
	}

	@Transactional
	public Trip position(long id, User u, Position p) {
		role(u, "DRIVER");
		db.queryForList("SELECT id FROM trips WHERE id=? FOR UPDATE", id);
		Trip t = get(id, u);
		if (!Set.of("EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT").contains(t.status()))
			throw error(409, "Start the trip before sharing location.");
		if (!Double.isFinite(p.lat()) || !Double.isFinite(p.lng()))
			throw error(400, "Coordinates must be finite.");
		db.update("UPDATE trips SET driver_lat=?,driver_lng=?,location_at=CURRENT_TIMESTAMP,eta_minutes=? WHERE id=?",
				p.lat(), p.lng(), p.etaMinutes(), id);
		if (p.etaMinutes() != null && p.etaMinutes() <= 5 && Set.of("EN_ROUTE", "ARRIVING").contains(t.status()))
			db.update(
					"INSERT IGNORE INTO notifications(user_id,trip_id,kind,message) SELECT ?,?,CONCAT('ARRIVING_SOON_',alert_generation),? FROM trips WHERE id=?",
					t.passengerId(), id,
					"Your shuttle is about " + p.etaMinutes() + " minutes away. Head to " + t.pickup().name() + ".",
					id);
		return get(id, u);
	}

	public List<Map<String, Object>> events(long id, User u) {
		get(id, u);
		return db.queryForList(
				"SELECT e.id,e.status,e.detail,e.created_at AS createdAt,u.name AS actor FROM trip_events e JOIN users u ON u.id=e.actor_id WHERE trip_id=? ORDER BY e.id",
				id);
	}

	public List<Map<String, Object>> drivers(User u) {
		role(u, "DISPATCHER");
		return db.queryForList(
				"SELECT u.id,u.name,u.email,u.phone,u.address,u.role,u.vehicle,u.active,u.seats,u.luggage_capacity AS luggageCapacity,u.vehicle_id AS vehicleId,CASE WHEN v.id IS NULL THEN NULL ELSE CONCAT(v.vehicle_year,' ',v.make,' ',v.model,' · ',v.color) END AS vehicleLabel,(SELECT AVG(score) FROM trip_ratings WHERE driver_id=u.id) AS averageRating,(SELECT COUNT(*) FROM trip_ratings WHERE driver_id=u.id) AS ratingCount,EXISTS(SELECT 1 FROM driver_documents dd WHERE dd.driver_id=u.id) AS hasLicenseDocument,(SELECT file_name FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseFileName,(SELECT content_type FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseContentType FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.role='DRIVER' AND (u.active=true OR u.blocked=true) ORDER BY u.name");
	}
}
