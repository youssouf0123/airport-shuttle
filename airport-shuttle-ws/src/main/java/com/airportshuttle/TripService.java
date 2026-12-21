package com.airportshuttle;

import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.*;
import java.time.*;
import java.util.*;

import org.springframework.beans.factory.annotation.Value;
import static com.airportshuttle.Auth.*;

@Service
public class TripService {
	public record Location(long id, String name, String detail, double lat, double lng, boolean airport) {
	}

	public record Trip(long id, long passengerId, String passengerName, Long driverId, Long sharedGroupId, String driverName,
			String vehicle, Location pickup, Location destination, Location via, boolean viaArrived, boolean viaCompleted, String flight, Instant pickupAt,
			int passengers, int bags, String notes, String dispatchNotes, String status, String rideType, int fareCents, Double distanceKm, int fareRateCentsPerKm, int fareDiscountPercent,
			double usdToXof, long fareXof, Long balanceXof, int version,
			Double driverLat, Double driverLng, Instant locationAt, Integer etaMinutes, String passengerPhone,
			Instant arrivedAt, Integer waitSeconds, String cancellationReason,
			Instant noShowAvailableAt,
			String driverPhone, String driverEmail, Instant createdAt,
			Instant updatedAt, Instant offerUntil, int offerFailures, String paymentMethod, Long cashDueXof) {
	}

	public record AssignmentOption(long driverId, String driverName, String vehicle, boolean available,
			boolean capacityAvailable, int vehicleCapacity, int passengersNeeded,
			int conflictCount, Instant nextConflictAt) {}

	public record HistoryTrip(Trip trip, String passengerEmail, String passengerPhone, String passengerAddress, String driverEmail, String driverPhone, String driverAddress, Integer ratingScore, String ratingComment) {}
	public record HistoryPage(List<HistoryTrip> content, int page, int size, long totalElements, int totalPages) {}
	public record DispatcherQueuePage(List<Trip> content, int page, int size, long totalElements, int totalPages,
			long pendingCount, long activeCount, long completedTodayCount, Map<Long,String> attentionReasons,
            boolean autoAssign, List<Map<String,Object>> documentAlerts,List<Map<String,Object>> assignmentNotices) {}
	public record SharedCandidatePage(List<Trip> content, int page, int size, long totalElements, int totalPages) {}

	public record Booking(@Min(1) long pickupId, @Min(1) long destinationId, @Size(max = 20) String flight,
			Instant pickupAt, boolean pickupNow, @Min(1) @Max(8) int passengers, @Min(0) @Max(12) int bags,
			@NotNull @Size(max = 500) String notes, String rideType, @NotBlank @Pattern(regexp="CASH|ORANGE_MONEY|MOOV_MONEY|WAVE") String paymentMethod, @NotBlank @Size(max = 80) String requestKey) {
        @AssertTrue(message="Choose immediate pickup or a scheduled pickup time.")
        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isPickupTimeValid() {
            return pickupNow == (pickupAt == null);
        }
	}

	public record Assign(@Min(1) long driverId, @Min(0) int version) {
	}

	public record Status(@NotBlank String status, @Min(0) int version) {
	}

	public record Route(@Min(1) long pickupId, @Min(1) long destinationId, Long viaId,
			@NotNull @Size(max = 500) String notes, @Min(0) int version, Integer expectedCents, Long expectedXof) {
	}

	public record Position(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
			@NotNull @DecimalMin("-180") @DecimalMax("180") Double lng, @Min(0) @Max(240) Integer etaMinutes, Boolean etaOnly) {
	}

	private final JdbcTemplate db;
	private final FareService fares;
	private final TripUpdates updates;
    private final RideSafety safety;
	private final org.springframework.transaction.support.TransactionTemplate writes;
	private final TextMessageService textMessages;
	private volatile Map<Long, Location> locationCache;
	private volatile long locationVersion;
	@Value("${shuttle.wait.grace-minutes:10}")
	private int waitGraceMinutes;
	private static final Set<String> TERMINAL = Set.of("COMPLETED", "CANCELLED");
	private static final Map<String, String> NEXT = Map.of("ASSIGNED", "ACCEPTED", "ACCEPTED", "EN_ROUTE", "EN_ROUTE",
			"ARRIVING", "ARRIVING", "BOARDING", "BOARDING", "IN_TRANSIT", "IN_TRANSIT", "COMPLETED");

	public TripService(RideSafety safety,TripUpdates updates, JdbcTemplate db, FareService fares, TextMessageService textMessages, org.springframework.transaction.PlatformTransactionManager transactions) {
		this.db = db;
		this.updates = updates;
        this.safety=safety;
		this.fares = fares;
		this.writes = new org.springframework.transaction.support.TransactionTemplate(transactions);
		this.textMessages=textMessages;
	}

	public List<Location> locations() {
		return List.copyOf(locationMap().values());
	}

	private List<Location> readLocations() {
		return db.query("SELECT * FROM locations ORDER BY id",
				(r, n) -> new Location(r.getLong("id"), r.getString("name"), r.getString("detail"), r.getDouble("lat"),
						r.getDouble("lng"), r.getBoolean("airport")));
	}

	public synchronized void invalidateLocationCache() {
		locationCache = null;
		locationVersion++;
	}

	private Map<Long, Location> locationMap() {
		// Never wait for a database connection while holding the cache monitor.
		while (true) {
			long version = locationVersion;
			var cached = locationCache;
			if (cached != null) return cached;
			Map<Long, Location> loaded = new LinkedHashMap<>();
			for (Location item : readLocations()) loaded.put(item.id(), item);
			synchronized (this) {
				if (version != locationVersion) continue;
				if (locationCache == null) locationCache = Collections.unmodifiableMap(loaded);
				return locationCache;
			}
		}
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
		boolean visible=r.getBoolean("gps_visible");
        Number distance = (Number) r.getObject("distance_km");
		return new Trip(r.getLong("id"), r.getLong("passenger_id"), r.getString("passenger_name"),
				(Long) r.getObject("driver_id"), (Long) r.getObject("shared_group_id"), r.getString("driver_name"), r.getString("vehicle"),
				places.get(r.getLong("pickup_id")), places.get(r.getLong("destination_id")),
				r.getObject("via_id") == null ? null : places.get(r.getLong("via_id")), r.getBoolean("via_arrived"), r.getBoolean("via_completed"), r.getString("flight"),
				r.getTimestamp("pickup_at").toInstant(), r.getInt("passengers"), r.getInt("bags"), r.getString("notes"),
				r.getString("dispatch_notes"), r.getString("status"), r.getString("ride_type"), r.getInt("fare_cents"),
				distance == null ? null : distance.doubleValue(), r.getInt("fare_rate_cents_per_km"), r.getInt("fare_discount_percent"), r.getDouble("usd_xof_rate"), r.getLong("fare_xof"), r.getObject("balance_xof")==null || includePassengerPhone ? null : r.getLong("balance_xof"), r.getInt("version"),
				visible ? (Double) r.getObject("gps_lat") : null, visible ? (Double) r.getObject("gps_lng") : null,
				visible ? r.getTimestamp("gps_at").toInstant() : null,
				visible && r.getBoolean("eta_fresh") ? (Integer) r.getObject("eta_minutes") : null, includePassengerPhone ? r.getString("passenger_phone") : null,
				r.getTimestamp("arrived_at") == null ? null : r.getTimestamp("arrived_at").toInstant(),
				(Integer) r.getObject("wait_seconds"), r.getString("cancellation_reason"),
				r.getTimestamp("arrived_at") == null ? null : r.getTimestamp("arrived_at").toInstant().plus(Duration.ofMinutes(Math.max(1, waitGraceMinutes))),
				includeDriverContact ? r.getString("driver_phone") : null,
				includeDriverContact ? r.getString("driver_email") : null,
				r.getTimestamp("created_at").toInstant(),
				r.getTimestamp("updated_at").toInstant(),
                !includeDriverContact && "ASSIGNED".equals(r.getString("status")) && r.getTimestamp("offer_until")!=null
                    ? r.getTimestamp("offer_until").toInstant() : null,
                includeDriverContact ? 0 : r.getInt("offer_failures"),
                includePassengerPhone && !"CASH".equals(r.getString("payment_method")) ? null : r.getString("payment_method"),
                "CASH".equals(r.getString("payment_method")) && Set.of("ARRIVING","BOARDING").contains(r.getString("status"))
                    ? Math.max(0L,r.getLong("balance_xof")) : null);
	}

	private static final String NET_BALANCE = "(CASE WHEN t.status='CANCELLED' THEN 0 ELSE t.fare_xof END) - "
		+"(SELECT COALESCE(SUM(CASE WHEN x.kind='PAYMENT' THEN x.amount_xof ELSE -x.amount_xof END),0) "
		+"FROM trip_transactions x WHERE x.trip_id=t.id AND x.status='CONFIRMED')";
	private static final String BALANCE=NET_BALANCE+" AS balance_xof";
	private static final String TRIP_VEHICLE = "CASE WHEN t.status IN ('COMPLETED','CANCELLED') THEN t.vehicle_snapshot "
			+ "ELSE (SELECT v.display_label FROM vehicles v WHERE v.id=d.vehicle_id AND v.active=true) END AS vehicle,"
            +"d.map_lat gps_lat,d.map_lng gps_lng,d.map_at gps_at,t.location_at>NOW()-INTERVAL 2 MINUTE eta_fresh,"
            +"(t.status IN "+DriverPresence.ACTIVE+" AND d.active AND NOT d.blocked AND "
            +DriverPresence.ONLINE.replace("u.","d.")+") gps_visible";
	private static final String SELECT = "SELECT t.*,"+BALANCE+",p.name passenger_name,p.phone passenger_phone,d.name driver_name,"+TRIP_VEHICLE+",d.phone driver_phone,d.email driver_email FROM trips t JOIN users p ON p.id=t.passenger_id LEFT JOIN users d ON d.id=t.driver_id ";

	private static final String DRIVER_LIST = SELECT;

	public List<Trip> list(User u) {
		return switch (u.role()) {
		case "PASSENGER" -> db.query(SELECT + "WHERE t.passenger_id=? AND t.status NOT IN ('COMPLETED','CANCELLED') ORDER BY t.pickup_at DESC", mapper(false, true), u.id());
		case "DRIVER" -> db.query(DRIVER_LIST + "WHERE t.driver_id=? AND t.status NOT IN ('COMPLETED','CANCELLED') ORDER BY t.pickup_at", mapper(true, false), u.id());
		default -> db.query(SELECT + "WHERE t.status NOT IN ('COMPLETED','CANCELLED') OR (t.status='COMPLETED' AND t.completed_at>=CURRENT_DATE AND t.completed_at<CURRENT_DATE + INTERVAL 1 DAY) ORDER BY t.pickup_at", mapper(false, false));
		};
	}

    void dispatchSettingChanged(){ updates.dutyChanged(); }

	public DispatcherQueuePage dispatcherQueue(User user, String status, String search, int requestedPage, int requestedSize) {
		role(user, "DISPATCHER");
		int page=Math.max(0,requestedPage),size=Set.of(5,10,20).contains(requestedSize)?requestedSize:5;
		String selectedStatus=status==null?"active":status.toLowerCase(Locale.ROOT);
		if(!Set.of("active","requested","completed","all","attention").contains(selectedStatus))throw error(400,"Choose a valid trip queue filter.");
		String active="t.status NOT IN ('COMPLETED','CANCELLED')";
		String completed="t.status='COMPLETED' AND t.completed_at>=CURRENT_DATE AND t.completed_at<CURRENT_DATE + INTERVAL 1 DAY";
		StringBuilder where=new StringBuilder(" WHERE ").append(switch(selectedStatus) {
			case "requested" -> "t.status='REQUESTED'";
			case "completed" -> completed;
			case "active" -> active;
			default -> "(("+active+") OR ("+completed+"))";
		});
		List<Object> args=new ArrayList<>();
		String overdue="t.status IN ('REQUESTED','ASSIGNED','ACCEPTED','EN_ROUTE') AND t.pickup_at<NOW()";
		String stalled="t.status IN ('ASSIGNED','REQUESTED') AND t.offer_failures>=3";
		String released="t.status='REQUESTED' AND EXISTS(SELECT 1 FROM notifications n WHERE n.trip_id=t.id AND n.kind LIKE 'RELEASED%')";
		String failure="EXISTS(SELECT 1 FROM sms_outbox o WHERE o.trip_id=t.id AND o.status IN ('UNKNOWN','FAILED')) OR EXISTS(SELECT 1 FROM notifications n JOIN push_deliveries d ON d.notification_id=n.id WHERE n.trip_id=t.id AND n.read_at IS NULL AND d.delivered=false AND d.attempts>=3)";
		String refund="("+NET_BALANCE+")<0";
		boolean attention=selectedStatus.equals("attention");
		if(attention) where=new StringBuilder(" WHERE (("+stalled+") OR ("+overdue+") OR ("+released+") OR ("+failure+") OR ("+refund+"))");
		String query=search==null?"":search.trim().toLowerCase(Locale.ROOT);
		if(!query.isEmpty()){where.append(" AND (CAST(t.id AS CHAR) LIKE ? OR LOWER(p.name) LIKE ? OR LOWER(COALESCE(t.flight,'')) LIKE ?)");String like="%"+query+"%";args.add(like);args.add(like);args.add(like);}
		String from=" FROM trips t JOIN users p ON p.id=t.passenger_id LEFT JOIN users d ON d.id=t.driver_id"+where;
		String countFrom=" FROM trips t"+(query.isEmpty()?"":" JOIN users p ON p.id=t.passenger_id")+where;
		Map<String,Object> summary=db.queryForMap("""
			SELECT (SELECT COUNT(*) FROM trips WHERE status='REQUESTED') pendingCount,
			       (SELECT COUNT(*) FROM trips WHERE status NOT IN ('COMPLETED','CANCELLED')) activeCount,
			       (SELECT COUNT(*) FROM trips WHERE status='COMPLETED'
			        AND completed_at>=CURRENT_DATE AND completed_at<CURRENT_DATE + INTERVAL 1 DAY) completedTodayCount
			""");
		long pending=((Number)summary.get("pendingCount")).longValue();
		long activeCount=((Number)summary.get("activeCount")).longValue();
		long completedCount=((Number)summary.get("completedTodayCount")).longValue();
		long total=!query.isEmpty()||attention ? db.queryForObject("SELECT COUNT(*)"+countFrom,Long.class,args.toArray())
				: switch(selectedStatus) {
					case "requested" -> pending;
					case "completed" -> completedCount;
					case "active" -> activeCount;
					default -> activeCount+completedCount;
				};
		List<Object> pageArgs=new ArrayList<>(args);pageArgs.add(size);pageArgs.add((long)page*size);
		Map<Long,String> reasons=new HashMap<>();
		String reasonColumn=attention?",CONCAT_WS(',',IF("+stalled+",'timeout',NULL),IF("+released+",'released',NULL),IF("+overdue+",'overdue',NULL),IF("+failure+",'notification',NULL),IF("+refund+",'refund',NULL)) AS reasons":"";
		RowMapper<Trip> tripMapper=mapper(false,false);
		List<Trip> content=db.query("SELECT t.*,"+BALANCE+",p.name passenger_name,p.phone passenger_phone,d.name driver_name,"+TRIP_VEHICLE+",d.phone driver_phone,d.email driver_email"+reasonColumn+from+" ORDER BY t.pickup_at,t.id LIMIT ? OFFSET ?",(rs,n)->{
			Trip trip=tripMapper.mapRow(rs,n);
			if(attention)reasons.put(trip.id(),rs.getString("reasons"));
			return trip;
		},pageArgs.toArray());
		return new DispatcherQueuePage(content,page,size,total,(int)Math.min(Integer.MAX_VALUE,(total+size-1)/size),pending,activeCount,completedCount,reasons,
            "1".equals(db.queryForObject("SELECT setting_value FROM app_settings WHERE setting_key='auto_dispatch'",String.class)),
            FleetValidity.alerts(db),
            db.queryForList("SELECT id,trip_id AS tripId,message,IF(kind LIKE 'LIMIT:%',1,0) AS escalation FROM notifications WHERE user_id=? AND read_at IS NULL AND (kind LIKE 'AUTO:%' OR kind LIKE 'LIMIT:%') ORDER BY escalation DESC,id DESC LIMIT 5", user.id()));
	}

	public SharedCandidatePage sharedRideCandidates(User user,int requestedPage,int requestedSize){
		role(user,"DISPATCHER");int page=Math.max(0,requestedPage),size=Set.of(5,10,20).contains(requestedSize)?requestedSize:5;
		String from=" FROM trips t JOIN users p ON p.id=t.passenger_id LEFT JOIN users d ON d.id=t.driver_id WHERE t.status='REQUESTED' AND t.driver_id IS NULL AND t.ride_type='SHARED'";
		long total=db.queryForObject("SELECT COUNT(*)"+from,Long.class);
		List<Trip> content=db.query("SELECT t.*,"+BALANCE+",p.name passenger_name,p.phone passenger_phone,d.name driver_name,"+TRIP_VEHICLE+",d.phone driver_phone,d.email driver_email"+from+" ORDER BY t.pickup_at,t.id LIMIT ? OFFSET ?",mapper(false,false),size,(long)page*size);
		return new SharedCandidatePage(content,page,size,total,(int)Math.min(Integer.MAX_VALUE,(total+size-1)/size));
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
			args.add(ReportDates.start(from));
		}
		if (to != null) {
			where.append(" AND t.pickup_at<?");
			args.add(ReportDates.after(to));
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
		List<HistoryTrip> content = db.query("SELECT t.*,"+(party.equals("DRIVER_SELF")?"NULL AS balance_xof":BALANCE)+",p.name passenger_name,d.name driver_name,"+TRIP_VEHICLE+",p.email passenger_email,p.phone passenger_phone,p.address passenger_address,d.email driver_email,d.phone driver_phone,d.address driver_address,rt.score rating_score,rt.comment rating_comment" + fromSql + " ORDER BY t.pickup_at DESC,t.id DESC LIMIT ? OFFSET ?",
				(r, n) -> new HistoryTrip(tripMapper.mapRow(r, n), party.equals("DRIVER_SELF") ? null : r.getString("passenger_email"), party.equals("DRIVER_SELF") ? null : r.getString("passenger_phone"), party.endsWith("SELF") ? null : r.getString("passenger_address"), party.equals("PASSENGER_SELF") ? null : r.getString("driver_email"), party.equals("PASSENGER_SELF") ? null : r.getString("driver_phone"), party.endsWith("SELF") ? null : r.getString("driver_address"), (Integer) r.getObject("rating_score"), party.equals("DRIVER_SELF") ? null : r.getString("rating_comment")), pageArgs.toArray());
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
		var groups=db.query("SELECT shared_group_id FROM trips WHERE id=? FOR UPDATE",(rs,n)->(Long)rs.getObject(1),id);
		if(!groups.isEmpty() && groups.get(0)!=null)
			db.queryForList("SELECT id FROM shared_ride_groups WHERE id=? FOR UPDATE",groups.get(0));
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
		if(inserted>0){List<String> recipients=db.query("SELECT u.phone FROM users u JOIN notification_preferences p ON p.user_id=u.id WHERE u.id=? AND p.sms_enabled=true",(rs,n)->rs.getString(1),passengerId);if(!recipients.isEmpty())textMessages.enqueue(tripId,recipients.get(0),"Airport Shuttle: "+message+" (Ride AS-"+tripId+")");}
	}

	public Trip book(User u, Booking b) {
		role(u, "PASSENGER");
		return reserve(u, List.of(b), null, null,null,null).get(0);
	}

	private static final com.fasterxml.jackson.databind.ObjectMapper BOOKING_JSON=new com.fasterxml.jackson.databind.ObjectMapper();
    private String fingerprint(Booking b) {
        try {
            byte[] bytes=BOOKING_JSON.writeValueAsBytes(List.of(
                b.pickupId(), b.destinationId(), b.pickupNow() ? "NOW" : b.pickupAt().toString(), Objects.toString(b.flight(),"").trim().toUpperCase(Locale.ROOT),
                b.passengers(),b.bags(),b.notes(),normalizeRideType(b.rideType())));
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch(java.io.IOException | java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }

    private Trip insertBooking(User u, Booking b, FareService.Quote quote) {
		String rideType = normalizeRideType(b.rideType());
		Instant now = Instant.now();
		if (!b.pickupNow() && (b.pickupAt().isBefore(now.plusSeconds(60))
				|| b.pickupAt().isAfter(now.plus(Duration.ofDays(180)))))
			throw error(400, "Pickup must be at least a minute from now and within 180 days.");
		db.update(
			"INSERT INTO trips(passenger_id,pickup_id,destination_id,flight,pickup_at,passengers,bags,notes,ride_type,fare_cents,distance_km,fare_rate_cents_per_km,usd_xof_rate,usd_xof_rate_at,fare_xof,fare_discount_percent,request_key,booking_fingerprint,payment_method) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
				u.id(), b.pickupId(), b.destinationId(), b.flight() == null ? "" : b.flight().trim().toUpperCase(Locale.ROOT),
				Timestamp.from(b.pickupNow() ? now : b.pickupAt()), b.passengers(), b.bags(), b.notes(), rideType, quote.usdCents(), quote.distanceKm(), quote.ratePerKmCents(),
				quote.usdToXof(), quote.rateFetchedAt() == null ? null : Timestamp.from(quote.rateFetchedAt()), quote.xofAmount(),quote.discountPercent(),
				b.requestKey(), fingerprint(b), b.paymentMethod());
		long id = db.queryForObject("SELECT id FROM trips WHERE passenger_id=? AND request_key=?", Long.class, u.id(),
				b.requestKey());
		updates.changed(u.id(), null);
		event(id, u, "REQUESTED", "Ride requested");
		return get(id, u);
	}

	public List<Trip> bookSeries(User user, List<Booking> bookings, String kind, String frequency) {
		role(user,"PASSENGER");
        validateSeries(bookings,kind,frequency);
        return reserve(user,bookings,kind,frequency,null,null);
    }

    void validateSeries(List<Booking> bookings,String kind,String frequency){
        if (bookings == null || bookings.isEmpty() || bookings.size() > 30)
			throw error(400, "A booking series must contain between 1 and 30 rides.");
		if (!Set.of("SINGLE", "ROUND_TRIP", "RECURRING").contains(kind))
			throw error(400, "Choose a valid booking type.");
		if (bookings.stream().skip(1).anyMatch(Booking::pickupNow))
            throw error(400,"Only the first pickup can be immediate.");
        if(kind.equals("SINGLE") && bookings.size()!=1)throw error(400,"Choose one ride.");
        if (kind.equals("ROUND_TRIP") && bookings.size() != 2)
			throw error(400, "A round trip must have an outbound and return ride.");
		if (kind.equals("RECURRING") && !Set.of("DAILY", "WEEKLY").contains(frequency))
			throw error(400, "Choose daily or weekly recurrence.");
		if (!kind.equals("RECURRING") && !frequency.equals("NONE"))
			throw error(400, "Only recurring bookings can use a repeat frequency.");
		}

    List<FareService.Quote> quotes(List<Booking> bookings){
        return bookings.stream().map(b -> {
            routeValid(b.pickupId(),b.destinationId(),null);
            return fares.quote(location(b.pickupId()),location(b.destinationId()),null,normalizeRideType(b.rideType()));
        }).toList();
    }

    List<Trip> reserve(User user, List<Booking> bookings, String kind, String frequency,
                       List<FareService.Quote> paidQuotes,String receipt) {
        if(receipt==null && bookings.stream().anyMatch(b->!"CASH".equals(b.paymentMethod())))
            throw error(409,"Complete electronic checkout before requesting a ride.");
		List<String> keys = bookings.stream().map(Booking::requestKey).toList();
		if (new HashSet<>(keys).size() != keys.size())
			throw error(400, "Each ride needs a distinct request key.");
		List<Trip> previous = replay(user, bookings, keys, kind, frequency);
		if (previous != null) return previous;

		// Routing may block on network I/O. Finish all quotes before taking a connection and lock.
		List<FareService.Quote> quotes = paidQuotes==null?quotes(bookings):paidQuotes;
        return writes.execute(tx -> {
			db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", user.id());
			List<Trip> concurrent = replay(user, bookings, keys, kind, frequency);
			if (concurrent != null) return concurrent;
			Long seriesId = null;
			if (kind != null) {
				db.update("INSERT INTO trip_series(passenger_id,kind,frequency) VALUES(?,?,?)", user.id(), kind, frequency);
				seriesId = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			}
			List<Trip> result = new ArrayList<>();
			for (int i = 0; i < bookings.size(); i++) {
				Trip trip = insertBooking(user, bookings.get(i), quotes.get(i));
				if (seriesId != null)
					db.update("UPDATE trips SET series_id=? WHERE id=? AND passenger_id=?", seriesId, trip.id(), user.id());
				if(receipt!=null){
                    db.update("INSERT INTO trip_transactions(trip_id,recorded_by,kind,provider,reference,amount_xof,status,confirmed_at) VALUES(?,?,'PAYMENT',?,?,?,'CONFIRMED',NOW())",
                        trip.id(),user.id(),bookings.get(i).paymentMethod(),receipt+(bookings.size()>1?"-"+(i+1):""),trip.fareXof());
                    trip=get(trip.id(),user);
                }
                result.add(trip);
			}
			return result;
		});
	}

	private record SavedRide(long id, String key, Long series, String kind, String frequency) {}

	private List<Trip> replay(User user, List<Booking> bookings, List<String> keys, String kind, String frequency) {
		List<Object> args = new ArrayList<>();
		args.add(user.id());
		args.addAll(keys);
		String marks = String.join(",", Collections.nCopies(keys.size(), "?"));
		var saved = db.query("SELECT t.id,t.request_key,t.series_id,s.kind,s.frequency FROM trips t " +
				"LEFT JOIN trip_series s ON s.id=t.series_id WHERE t.passenger_id=? AND t.request_key IN (" +
				marks + ") ORDER BY t.id", (r,n) -> new SavedRide(r.getLong(1), r.getString(2),
						r.getObject(3, Long.class), r.getString(4), r.getString(5)), args.toArray());
		if (saved.isEmpty()) return null;
		Long series = saved.get(0).series();
		if (!keys.equals(saved.stream().map(SavedRide::key).toList()) ||
				saved.stream().anyMatch(row -> !Objects.equals(series, row.series()) ||
						!Objects.equals(kind, row.kind()) || !Objects.equals(frequency, row.frequency())) ||
				(series != null && db.queryForObject("SELECT COUNT(*) FROM trips WHERE series_id=?", Long.class, series) != keys.size()))
			throw error(409, "This request overlaps an earlier booking. Check My Rides before trying again.");
		for (int i=0; i<bookings.size(); i++) {
            var b=bookings.get(i);
            String fingerprint=db.queryForObject("SELECT booking_fingerprint FROM trips WHERE id=?",String.class,saved.get(i).id());
            String method=db.queryForObject("SELECT payment_method FROM trips WHERE id=?",String.class,saved.get(i).id());
            if(!Objects.equals(method,b.paymentMethod()) || fingerprint!=null && !fingerprint.equals(fingerprint(b)))
                throw error(409,"This booking key was used with different details. Check My Rides before retrying.");
        }
        return saved.stream().map(row -> get(row.id(), user)).toList();
	}

	public Map<String, Object> sharedGroup(User dispatcher, List<Long> tripIds, long driverId,int limit,boolean preview,String previewKey) {
		role(dispatcher, "DISPATCHER");
		if (tripIds == null || tripIds.size() < 2 || tripIds.size() > 8 || new HashSet<>(tripIds).size() != tripIds.size())
			throw error(400, "Select between 2 and 8 distinct rides to group.");
		String marks = String.join(",", Collections.nCopies(tripIds.size(), "?"));
		String selection="SELECT t.id,t.version,t.passenger_id,t.pickup_id,t.destination_id,t.pickup_at,t.passengers,t.bags,t.status,t.ride_type,t.driver_id FROM trips t WHERE t.id IN ("+marks+") ORDER BY t.pickup_at,t.id";
		var rides=db.queryForList(selection,tripIds.toArray());
		if(limit<0 || limit>120)throw error(400,"Choose a detour limit between 0 and 120 minutes.");
		if (rides.size() != tripIds.size() || rides.stream().anyMatch(t -> !"REQUESTED".equals(t.get("status")) || t.get("driver_id") != null || !"SHARED".equalsIgnoreCase(Objects.toString(t.get("ride_type"), ""))))
			throw error(409, "Only unassigned shared rides can be grouped.");
		if(!sharedRouteCompatible(rides)) throw error(409,"Every shared pickup must be in a compatible area or along an earlier ride's route.");
		if(preview){
			var trips=db.query(SELECT+" WHERE t.id IN ("+marks+") ORDER BY t.pickup_at,t.id",mapper(false,false),tripIds.toArray());
			if(db.queryForList("SELECT id FROM users u WHERE id=? AND "+DriverPresence.ONLINE,driverId).isEmpty())
                throw error(409,"Choose an online driver.");
            FleetValidity.require(db,driverId,trips.get(trips.size()-1).pickupAt());
            var capacity=vehicleCapacity(driverId);
			if(Duration.between(trips.get(0).pickupAt(),trips.get(trips.size()-1).pickupAt()).compareTo(Duration.ofHours(1))>0)
				throw error(409,"Grouped rides must be scheduled within 60 minutes.");
			return detours(planStops(trips,capacity,Map.of()),limit);
		}
		return writes.execute(tx->{
			var locked=db.queryForList(selection+" FOR UPDATE",tripIds.toArray());
			if(!rides.equals(locked))throw error(409,"A selected ride changed. Refresh the group and try again.");
			return assignGroup(dispatcher,tripIds,driverId,locked,marks,limit,previewKey);
		});
	}

	private Map<String,Object> assignGroup(User dispatcher,List<Long> tripIds,long driverId,List<Map<String,Object>> rides,String marks,int limit,String previewKey) {
		Instant earliest=((Timestamp)rides.get(0).get("pickup_at")).toInstant();
		Instant latest=((Timestamp)rides.get(rides.size()-1).get("pickup_at")).toInstant();
		int seats=rides.stream().mapToInt(r->((Number)r.get("passengers")).intValue()).sum();
		int bags=rides.stream().mapToInt(r->((Number)r.get("bags")).intValue()).sum();
		if(Duration.between(earliest,latest).toMinutes()>60) throw error(409,"Grouped rides must be scheduled within 60 minutes of each other.");
		db.query("SELECT u.id FROM users u JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.id=? AND u.role='DRIVER' AND u.active=true AND u.blocked=false AND "+DriverPresence.ONLINE+" FOR UPDATE",(rs,n)->rs.getLong(1),driverId).stream().findFirst().orElseThrow(()->error(404,"Available driver not found."));
		FleetValidity.require(db,driverId,latest);
		int conflicts=db.queryForObject("SELECT COUNT(*) FROM trips WHERE driver_id=? AND status NOT IN ('COMPLETED','CANCELLED') AND pickup_at>? AND pickup_at<? AND id NOT IN ("+marks+")",Integer.class,buildArgs(driverId,Timestamp.from(earliest.minus(Duration.ofMinutes(90))),Timestamp.from(latest.plus(Duration.ofMinutes(90))),tripIds));
		if(conflicts>0) throw error(409,"The driver has another ride within the 90-minute scheduling window.");
		db.update("INSERT INTO shared_ride_groups(dispatcher_id,driver_id,max_detour_minutes) VALUES(?,?,?)",dispatcher.id(),driverId,limit);
		long groupId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
		for(Map<String,Object> ride:rides){long id=((Number)ride.get("id")).longValue();db.update("UPDATE trips SET driver_id=?,shared_group_id=?,status='ASSIGNED',offer_until=NOW(3)+INTERVAL 60 SECOND,offer_expired=FALSE,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",driverId,groupId,id);db.update("INSERT INTO trip_events(trip_id,actor_id,status,detail) VALUES(?,?,'ASSIGNED','Assigned as part of a shared ride group')",id,dispatcher.id());long passenger=((Number)ride.get("passenger_id")).longValue();updates.changed(passenger,driverId);notifyPassenger(id,passenger,"SHARED_ASSIGNED_"+groupId,"A driver has been assigned to your shared shuttle ride.");}
		replanGroup(groupId,previewKey);
		var itinerary=stopsForGroup(groupId);
		return Map.of("groupId",groupId,"driverId",driverId,"tripIds",tripIds,"passengers",seats,"bags",bags,"itinerary",itinerary);
	}

	private boolean sharedRouteCompatible(List<Map<String,Object>> rides){
		List<Location> pickups=rides.stream().map(ride->location(((Number)ride.get("pickup_id")).longValue())).toList();
		List<Location> dropoffs=rides.stream().map(ride->location(((Number)ride.get("destination_id")).longValue())).toList();
		Map<Integer,List<List<Double>>> paths=new HashMap<>();
		for(int next=1;next<rides.size();next++){
			boolean compatible=false;
			for(int prior=0;prior<next && !compatible;prior++){
				Location start=pickups.get(prior),end=dropoffs.get(prior),pickup=pickups.get(next);
				compatible=distanceKm(start,pickup)<=5 && distanceKm(end,dropoffs.get(next))<=8;
				if(!compatible){
					var path=paths.computeIfAbsent(prior,index->routeGeometry(start,end));
					compatible=path.size()>1?nearPolyline(pickup,path):onStraightSegment(pickup,start,end);
				}
			}
			if(!compatible)return false;
		}
		return true;
	}

	// Preview and confirmation often need the same pickup-to-dropoff polyline.
	// Only cache successful fixed-location routes. Live GPS coordinates never enter this cache.
	private record Segment(long start, long end) {}
	private record Geometry(List<List<Double>> points, long expires) {}
	private final Map<Segment,Geometry> pathsBySegment = Collections.synchronizedMap(
			new LinkedHashMap<>(32, .75f, true) {
				@Override protected boolean removeEldestEntry(Map.Entry<Segment,Geometry> eldest) {
					return size()>64;
				}
			});

	private List<List<Double>> routeGeometry(Location start,Location end){
		var segment = new Segment(start.id(), end.id());
		var cached = pathsBySegment.get(segment);
		if (cached!=null && cached.expires()>System.currentTimeMillis()) return cached.points();
		try {
			var path=fares.route(List.of(new double[]{start.lng(),start.lat()},new double[]{end.lng(),end.lat()})).coordinates();
			if (path.size()>1 && path.size()<=2000)
				pathsBySegment.put(segment,new Geometry(path,System.currentTimeMillis()+120000));
			return path;
		} catch(org.springframework.web.server.ResponseStatusException unavailable) {
			return List.of();
		}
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
	// Completed stops retain their order. Only outstanding stops are replanned.
	private record PlannedStop(Trip trip, String type, Location location) {}
	private boolean visited(PlannedStop stop) {
		Trip t = stop.trip();
		return switch (stop.type()) {
			case "PICKUP" -> Set.of("IN_TRANSIT","COMPLETED").contains(t.status());
			case "VIA" -> t.viaCompleted();
			default -> t.status().equals("COMPLETED");
		};
	}
	private void replanGroup(long group,String previewKey) {
		int limit=db.queryForObject("SELECT max_detour_minutes FROM shared_ride_groups WHERE id=? FOR UPDATE",Integer.class,group);
		var rides = db.query(SELECT + "WHERE t.shared_group_id=? AND t.status<>'CANCELLED' ORDER BY t.pickup_at,t.id",mapper(false,false),group);
		if (rides.isEmpty()) return;
		Map<String,Integer> previous=new HashMap<>();
		db.query("SELECT trip_id,stop_type,sequence_no FROM shared_ride_stops WHERE group_id=?",rs->{previous.put(rs.getLong(1)+rs.getString(2),rs.getInt(3));},group);
		var ordered=planStops(rides,vehicleCapacity(rides.get(0).driverId()),previous);

		var result=detours(ordered,limit);
		if(previewKey!=null && !previewKey.equals(result.get("previewKey")))throw error(409,"The itinerary changed. Preview the group again.");
		if(!Boolean.TRUE.equals(result.get("allowed")))throw error(409,"A rider exceeds the shared-ride detour limit.");
		db.update("DELETE FROM shared_ride_stops WHERE group_id=?",group);
		var batch = new ArrayList<Object[]>(ordered.size());
		for (PlannedStop stop : ordered)
			batch.add(new Object[]{group,batch.size()+1,stop.trip().id(),stop.type(),stop.location().id()});
		db.batchUpdate("INSERT INTO shared_ride_stops(group_id,sequence_no,trip_id,stop_type,location_id) VALUES(?,?,?,?,?)",batch);
	}
	private Map<String,Object> vehicleCapacity(long driverId){
		return db.queryForList("SELECT v.seatbelts,u.luggage_capacity FROM users u JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.id=? AND u.role='DRIVER' AND u.active=true AND u.blocked=false",driverId)
			.stream().findFirst().orElseThrow(()->error(409,"Choose an available driver with an active vehicle."));
	}
	private List<PlannedStop> planStops(List<Trip> rides,Map<String,Object> capacity,Map<String,Integer> previous){
		int seats=((Number)capacity.get("seatbelts")).intValue(),bags=((Number)capacity.get("luggage_capacity")).intValue();
		List<PlannedStop> pending=new ArrayList<>();
		for (Trip ride : rides) {
			pending.add(new PlannedStop(ride,"PICKUP",ride.pickup()));
			if (ride.via()!=null) pending.add(new PlannedStop(ride,"VIA",ride.via()));
			pending.add(new PlannedStop(ride,"DROPOFF",ride.destination()));
		}
		List<PlannedStop> ordered=new ArrayList<>(pending.stream().filter(this::visited)
			.sorted(Comparator.comparingInt(stop->previous.getOrDefault(stop.trip().id()+stop.type(),Integer.MAX_VALUE))).toList());
		pending.removeAll(ordered);
		Set<Long> onboard=new HashSet<>();
		int passengers=0,luggage=0;
		for(Trip ride:rides) if ("IN_TRANSIT".equals(ride.status())) {
			onboard.add(ride.id()); passengers+=ride.passengers(); luggage+=ride.bags();
		}
		Set<Long> remainingVia = new HashSet<>();
		for (var stop : pending) if ("VIA".equals(stop.type())) remainingVia.add(stop.trip().id());
		Location current=ordered.isEmpty()?rides.get(0).pickup():ordered.get(ordered.size()-1).location();
		while(!pending.isEmpty()) {
			PlannedStop next=null;
			double best=Double.POSITIVE_INFINITY;
			for(PlannedStop candidate:pending) {
				Trip ride=candidate.trip();
				boolean pickup=candidate.type().equals("PICKUP");
				if(pickup && (passengers+ride.passengers()>seats || luggage+ride.bags()>bags)) continue;
				if(!pickup && !onboard.contains(ride.id())) continue;
				if(candidate.type().equals("DROPOFF") && remainingVia.contains(ride.id())) continue;
				boolean underway=pickup && Set.of("EN_ROUTE","ARRIVING","BOARDING").contains(ride.status()) || candidate.type().equals("VIA") && ride.viaArrived();
				double distance=underway?-1:distanceKm(current,candidate.location());
				if(distance<best){best=distance;next=candidate;}
			}
			if(next==null) throw error(409,"Vehicle capacity cannot accommodate the remaining passengers or luggage.");
			Trip ride=next.trip();
			if(next.type().equals("PICKUP")) {onboard.add(ride.id());passengers+=ride.passengers();luggage+=ride.bags();}
			if(next.type().equals("DROPOFF")) {onboard.remove(ride.id());passengers-=ride.passengers();luggage-=ride.bags();}
			if ("VIA".equals(next.type())) remainingVia.remove(ride.id());
			pending.remove(next);ordered.add(next);current=next.location();
		}
		return ordered;
	}
	private double travelMinutes(Location from,Location to){
		// Planning estimate: road allowance of 25%, average speed of 30 km/h.
		return distanceKm(from,to)*1.25*2;
	}
	private Map<String,Object> detours(List<PlannedStop> stops,int limit){
		Map<Long,Double> boarded=new HashMap<>();
		List<Map<String,Object>> riders=new ArrayList<>();
		double clock=0;
		Location previous=stops.get(0).location();
		boolean allowed=true;
		for(PlannedStop stop:stops){
			clock+=travelMinutes(previous,stop.location());
			Trip t=stop.trip();
			if(stop.type().equals("DROPOFF")){
				double direct=t.via()==null?travelMinutes(t.pickup(),t.destination()):
					travelMinutes(t.pickup(),t.via())+2+travelMinutes(t.via(),t.destination());
				double shared=clock-boarded.get(t.id());
				int extra=(int)Math.ceil(Math.max(0,shared-direct-0.000001));
				allowed &= extra<=limit;
				riders.add(Map.of("tripId",t.id(),"passengerName",t.passengerName(),"directMinutes",Math.round(direct),
					"sharedMinutes",Math.round(shared),"extraMinutes",extra));
			}
			clock+=2; // Boarding, drop-off or the rider's own intermediate stop.
			if(stop.type().equals("PICKUP"))boarded.put(t.id(),clock);
			previous=stop.location();
		}
		StringBuilder key=new StringBuilder().append(limit);
		for(var stop:stops)key.append('|').append(stop.trip().id()).append('/').append(stop.type()).append('/').append(stop.location().id());
		String previewKey=UUID.nameUUIDFromBytes(key.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
		return Map.of("riders",riders,"allowed",allowed,"maxDetourMinutes",limit,"previewKey",previewKey);

	}

	private void detach(Trip trip) {
		if(trip.sharedGroupId()==null)return;
		db.update("DELETE FROM shared_ride_stops WHERE group_id=? AND trip_id=?",trip.sharedGroupId(),trip.id());
		db.update("UPDATE trips SET shared_group_id=NULL WHERE id=?",trip.id());
	}

	public List<Map<String,Object>> sharedItinerary(long tripId,User user){
		role(user,"DRIVER","DISPATCHER");
		Trip trip=get(tripId,user);if(trip.sharedGroupId()==null)throw error(404,"This ride is not part of a shared group.");
		return stopsForGroup(trip.sharedGroupId());
	}

	private List<Map<String,Object>> stopsForGroup(long groupId) {
		return db.query("SELECT s.sequence_no AS sequence,s.trip_id AS tripId,s.stop_type AS type,s.location_id AS locationId,l.name AS locationName,p.name AS passengerName FROM shared_ride_stops s JOIN locations l ON l.id=s.location_id JOIN trips t ON t.id=s.trip_id JOIN users p ON p.id=t.passenger_id WHERE s.group_id=? ORDER BY s.sequence_no",(rs,n)->{Map<String,Object> stop=new LinkedHashMap<>();for(String col:List.of("sequence","tripId","type","locationId","locationName","passengerName"))stop.put(col,rs.getObject(col));return stop;},groupId);
	}

	private Object[] buildArgs(long driverId, Timestamp from, Timestamp to, List<Long> ids) {
		List<Object> args=new ArrayList<>(List.of(driverId,from,to));args.addAll(ids);return args.toArray();
	}

    public record CashReceipt(@NotNull @Min(0) Integer version,@Positive long amountXof,@NotNull UUID requestId){}

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Trip collect(long id,User driver,CashReceipt cash){
        role(driver,"DRIVER");
        db.queryForList("SELECT id FROM trips WHERE id=? FOR UPDATE",id);
        Trip t=get(id,driver);
        String ref="AS-CASH-"+cash.requestId();
        if(!db.queryForList("SELECT id FROM trip_transactions WHERE trip_id=? AND recorded_by=? AND amount_xof=? AND reference=? AND provider='CASH' AND kind='PAYMENT' AND status='CONFIRMED'",
                id,driver.id(),cash.amountXof(),ref).isEmpty())return t;
        if(!"BOARDING".equals(t.status()) || t.version()!=cash.version() ||
                !Objects.equals(t.cashDueXof(),cash.amountXof()))
            throw error(409,"Check the latest ride and cash amount before confirming.");
        if(!db.queryForList("SELECT id FROM trip_transactions WHERE trip_id=? AND status='PENDING'",id).isEmpty())
            throw error(409,"A payment is pending. Contact dispatch before collecting cash.");
        db.update("INSERT INTO trip_transactions(trip_id,recorded_by,kind,provider,reference,amount_xof,status,confirmed_at) VALUES(?,?,'PAYMENT','CASH',?,?,'CONFIRMED',NOW())",
                id,driver.id(),ref,cash.amountXof());
        db.update("UPDATE trips SET version=version+1 WHERE id=?",id);
        event(id,driver,"BOARDING","Cash received: "+cash.amountXof()+" CFA");
        updates.changed(t.passengerId(),driver.id());
        return get(id,driver);
    }

	// Recheck conflicts after acquiring the driver lock, even if another writer just committed.
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
	public Trip assign(long id, User u, Assign a) {
		role(u, "DISPATCHER");
		Trip t = lock(id, u, a.version());
		if (!Set.of("REQUESTED", "ASSIGNED").contains(t.status()))
			throw error(409, "A ride cannot be reassigned after the driver accepts it. The driver must release it back to dispatch first.");
		detach(t);
		var drivers = db.queryForList("SELECT u.*,v.seatbelts AS vehicle_capacity FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.id=? AND u.role='DRIVER' AND u.active=true AND u.blocked=false AND "+DriverPresence.ONLINE+" FOR UPDATE",
				a.driverId());
		if (drivers.isEmpty())
			throw error(409, "Choose an online driver.");
		var d = drivers.get(0);
		Object rawCapacity = d.get("vehicle_capacity");
		int vehicleCapacity = rawCapacity instanceof Number n ? n.intValue() : 0;
		if (vehicleCapacity < t.passengers())
			throw error(409, "This driver needs an active vehicle with at least " + t.passengers() + " seatbelts.");
		int conflicts = db.queryForObject(
				"SELECT COUNT(*) FROM trips WHERE driver_id=? AND id<>? AND status NOT IN ('COMPLETED','CANCELLED') AND pickup_at>? AND pickup_at<?",
				Integer.class, a.driverId(), id, Timestamp.from(t.pickupAt().minusSeconds(5400)), Timestamp.from(t.pickupAt().plusSeconds(5400)));
		if (conflicts > 0)
			throw error(409, "Driver has another trip within 90 minutes of this pickup.");
        FleetValidity.require(db,a.driverId(),t.pickupAt());
        saveAssignment(t,a.driverId(),(String)d.get("name"),u);
        return get(id,u);
    }

    // The scheduler holds the pending trip and driver locks in this transaction.
    void assignAutomatically(long id,long driverId,boolean separate) {
        Trip t=db.queryForObject(SELECT+"WHERE t.id=? AND (t.status='REQUESTED' OR (t.status='ASSIGNED' AND t.offer_until<=NOW(3)))",
                mapper(false,false),id);
        FleetValidity.require(db,driverId,t.pickupAt());
        if(separate) detach(t);
        saveAssignment(t,driverId,db.queryForObject("SELECT name FROM users WHERE id=?",String.class,driverId),null);
    }

    void recordOfferFailure(long id, long driver, boolean timeout) {
        db.update("UPDATE trips SET offer_failures=offer_failures+1,offer_expired=? WHERE id=?",timeout,id);
        if(timeout){
            db.update("INSERT IGNORE INTO offer_rotation(trip_id,driver_id) VALUES(?,?)",id,driver);
            db.update("""
                INSERT INTO trip_events(trip_id,actor_id,status,detail)
                SELECT ?,NULL,'OFFER_TIMEOUT',CONCAT('No response within 60 seconds from ',name)
                FROM users WHERE id=?
                """,id,driver);
        }
        db.update("""
            INSERT INTO notifications(user_id,trip_id,kind,message)
            SELECT u.id,t.id,CONCAT('LIMIT:',t.version,':',u.id),'Three unanswered or declined offers'
            FROM users u JOIN trips t ON t.id=? AND t.offer_failures=3
            WHERE u.role='DISPATCHER' AND u.active AND NOT u.blocked
            """,id);
    }

    void returnUnanswered(long id) {
        Trip t=db.queryForObject(SELECT+"WHERE t.id=?",mapper(false,false),id);
        detach(t);
        db.update("""
            UPDATE trips SET status='REQUESTED',driver_id=NULL,offer_until=NULL,offer_expired=FALSE,
                version=version+1,updated_at=NOW() WHERE id=?
            """,id);
        db.update("UPDATE notifications SET read_at=NOW() WHERE trip_id=? AND read_at IS NULL AND kind NOT LIKE 'LIMIT:%'",id);
        db.update("INSERT INTO trip_events(trip_id,actor_id,status,detail) VALUES(?,NULL,'REQUESTED','No available driver after timeout. Retrying automatically.')",id);
        notifyPassenger(id,t.passengerId(),"RELEASED_"+(t.version()+1),"Your driver did not respond. We are looking for another driver.");
        updates.changed(t.passengerId(),t.driverId());
    }

    void offerChanged(long passenger,long driver){updates.changed(passenger,driver);}

    private void saveAssignment(Trip t,long driverId,String name,User actor) {
        long id=t.id();
		db.update(
			"UPDATE trips SET driver_id=?,status='ASSIGNED',offer_until=NOW(3)+INTERVAL 60 SECOND,offer_expired=FALSE,driver_lat=NULL,driver_lng=NULL,location_at=NULL,eta_minutes=NULL,arrived_at=NULL,wait_seconds=NULL,cancellation_reason=NULL,alert_generation=alert_generation+1,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				driverId, id);
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL AND kind NOT LIKE 'LIMIT:%'", id);
		if (t.driverId() != null) updates.changed(t.passengerId(), t.driverId());
		updates.changed(t.passengerId(), driverId);
		if (actor != null) {
            event(id, actor, "ASSIGNED", "Assigned to " + name);
        } else {
            db.update("INSERT INTO trip_events(trip_id,actor_id,status,detail) VALUES(?,NULL,'ASSIGNED',?)",
                    id,"Automatically assigned to "+name);
            db.update("""
                INSERT INTO notifications(user_id,trip_id,kind,message)
                SELECT id,?,CONCAT('AUTO:',?,':',id),? FROM users
                WHERE role='DISPATCHER' AND active AND NOT blocked
                """,id,t.version()+1,name);
        }
		notifyPassenger(id, t.passengerId(), "ASSIGNED_" + (t.version()+1), t.driverId()==null?"A driver has been assigned to your ride.":"Your assigned driver has changed. Check My Rides for the updated details.");
	}

	public List<AssignmentOption> assignmentOptions(long tripId, User user) {
		role(user, "DISPATCHER");
		Trip target = get(tripId, user);
		if (!Set.of("REQUESTED", "ASSIGNED").contains(target.status()))
			throw error(409, "Assignment options are available only before a driver accepts the ride.");
		return db.query("SELECT u.id,u.name,v.display_label AS vehicle,v.seatbelts vehicle_capacity,COUNT(t.id) conflict_count,MIN(t.pickup_at) next_conflict "
				+ "FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true "
				+ "LEFT JOIN trips t ON t.driver_id=u.id AND t.id<>? "
				+ "AND t.status NOT IN ('COMPLETED','CANCELLED') AND t.pickup_at>? AND t.pickup_at<? "
				+ "WHERE u.role='DRIVER' AND u.active=true AND u.blocked=false AND "+DriverPresence.ONLINE+" AND "+FleetValidity.validThrough("GREATEST(UTC_DATE(),DATE(?))")+" GROUP BY u.id,u.name,v.display_label,v.seatbelts ORDER BY u.name",
				(r, n) -> {
					int conflicts = r.getInt("conflict_count");
					Timestamp next = r.getTimestamp("next_conflict");
					int capacity = r.getInt("vehicle_capacity");
					boolean hasVehicle = !r.wasNull() && capacity > 0;
					boolean capacityAvailable = hasVehicle && capacity >= target.passengers();
					return new AssignmentOption(r.getLong("id"), r.getString("name"), r.getString("vehicle"),
							conflicts == 0 && capacityAvailable, capacityAvailable, capacity, target.passengers(),
							conflicts, next == null ? null : next.toInstant());
				}, tripId, Timestamp.from(target.pickupAt().minusSeconds(5400)), Timestamp.from(target.pickupAt().plusSeconds(5400)),Timestamp.from(target.pickupAt()),Timestamp.from(target.pickupAt()));
	}

	// Recheck conflicts after acquiring the driver lock, even if another writer just committed.
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
	public Trip status(long id, User u, Status s) {
		Trip t = lock(id, u, s.version());
		if (s.status().equals("ARRIVED_AT_STOP") || s.status().equals("CONFIRM_STOP")) {
			role(u, "DRIVER");
			if (!Objects.equals(t.driverId(), u.id()) || !"IN_TRANSIT".equals(t.status()) || t.via() == null || t.viaCompleted())
				throw error(409, "There is no pending intermediate stop for this ride.");
			validateSharedItineraryProgress(t,s.status());
			if (s.status().equals("ARRIVED_AT_STOP")) {
				if (t.viaArrived()) throw error(409, "Confirm the current stop before continuing.");
				db.update("UPDATE trips SET via_arrived=TRUE,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?", id);
				updates.changed(t.passengerId(), t.driverId());
				event(id, u, "ARRIVED_AT_STOP", "Driver arrived at intermediate stop: " + t.via().name());
				notifyPassenger(id, t.passengerId(), "VIA_ARRIVED_" + (t.version()+1), "Your driver arrived at the added stop.");
			} else {
				if (!t.viaArrived()) throw error(409, "Mark arrival at the intermediate stop before confirming it.");
				db.update("UPDATE trips SET via_arrived=FALSE,via_completed=TRUE,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?", id);
				updates.changed(t.passengerId(), t.driverId());
				event(id, u, "STOP_CONFIRMED", "Intermediate stop confirmed; continuing to final destination");
				notifyPassenger(id, t.passengerId(), "VIA_CONFIRMED_" + (t.version()+1), "The added stop is complete. Your ride is continuing to the final destination.");
			}
			return get(id, u);
		}
		if (s.status().equals("COMPLETED") && t.via() != null && !t.viaCompleted())
			throw error(409, "Complete the added stop before completing the trip at its final destination.");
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
			if ("ACCEPTED".equals(s.status()) && db.queryForObject(
                    "SELECT COUNT(*) FROM trips WHERE id=? AND offer_until<=NOW(3) AND NOT offer_expired",Integer.class,id)>0)
                throw error(409,"The offer timed out. Refresh to check the current assignment.");
            if (Set.of("ACCEPTED","EN_ROUTE").contains(s.status()) &&
                db.queryForList("SELECT id FROM users u WHERE id=? AND "+DriverPresence.ONLINE+" FOR UPDATE",u.id()).isEmpty())
                throw error(409,"Go online with location sharing before accepting or starting a ride.");
            if (Set.of("ACCEPTED","EN_ROUTE").contains(s.status()))
                FleetValidity.require(db,u.id(),t.pickupAt());
            if ("IN_TRANSIT".equals(s.status()) && db.queryForObject(
                "SELECT COUNT(*) FROM trips t WHERE t.id=? AND payment_method IS NOT NULL AND ("+NET_BALANCE+")>0",Integer.class,id)>0)
                throw error(409,"Payment is required before starting this ride.");
            validateSharedItineraryProgress(t, s.status());
            if (s.status().equals("EN_ROUTE")) {
				if(t.sharedGroupId()!=null){
					int unaccepted=db.queryForObject("SELECT COUNT(*) FROM trips WHERE shared_group_id=? AND status IN ('ASSIGNED','REQUESTED')",Integer.class,t.sharedGroupId());
					if(unaccepted>0)throw error(409,"Accept every ride in the shared group before starting the route.");
				}
				db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE", u.id());
				String activeConflictSql = t.sharedGroupId() == null
						? "SELECT COUNT(*) FROM trips WHERE driver_id=? AND id<>? AND status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT')"
						: "SELECT COUNT(*) FROM trips WHERE driver_id=? AND id<>? AND status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT') AND (shared_group_id IS NULL OR shared_group_id<>?)";
				int activeConflicts = t.sharedGroupId() == null
						? db.queryForObject(activeConflictSql, Integer.class, u.id(), id)
						: db.queryForObject(activeConflictSql, Integer.class, u.id(), id, t.sharedGroupId());
				if (activeConflicts > 0)
					throw error(409, "Finish your active trip before starting another.");
			}
		}
		if (s.status().equals("REQUESTED")) {
            if("ASSIGNED".equals(t.status()))recordOfferFailure(id,u.id(),false);
            detach(t);
            db.update("UPDATE notifications SET read_at=NOW() WHERE trip_id=? AND kind LIKE 'AUTO:%' AND read_at IS NULL",id);
        }
		String cancellationReason = s.status().equals("CANCELLED")
				? (u.role().equals("PASSENGER") ? "PASSENGER_CANCELLED" : "DISPATCHER_CANCELLED") : null;
		if ("ACCEPTED".equals(s.status()) || TERMINAL.contains(s.status())) {
            db.update("DELETE FROM offer_rotation WHERE trip_id=?",id);
            db.update("UPDATE notifications SET read_at=NOW() WHERE trip_id=? AND kind LIKE 'LIMIT:%' AND read_at IS NULL",id);
            if("ACCEPTED".equals(s.status()))db.update("UPDATE trips SET offer_failures=0 WHERE id=?",id);
        }
		db.update("UPDATE trips SET status=?,driver_id=?,offer_until=NULL,offer_expired=FALSE,completed_at=IF(?='COMPLETED',CURRENT_TIMESTAMP,NULL),"
				+ "vehicle_snapshot=IF(? IN ('COMPLETED','CANCELLED'),?,NULL),arrived_at=CASE WHEN ?='ARRIVING' THEN COALESCE(arrived_at,CURRENT_TIMESTAMP) ELSE arrived_at END,"
				+ "wait_seconds=CASE WHEN ? IN ('BOARDING','CANCELLED') AND arrived_at IS NOT NULL THEN TIMESTAMPDIFF(SECOND,arrived_at,CURRENT_TIMESTAMP) ELSE wait_seconds END,"
				+ "cancellation_reason=COALESCE(?,cancellation_reason),version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				s.status(), s.status().equals("REQUESTED") ? null : t.driverId(), s.status(), s.status(), t.vehicle(), s.status(), s.status(), cancellationReason, id);
		if ("ACCEPTED".equals(s.status()))safety.accepted(id);
        if (TERMINAL.contains(s.status()) || "REQUESTED".equals(s.status()))safety.end(id);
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
		updates.changed(t.passengerId(), t.driverId());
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
		db.update("UPDATE trips SET status='CANCELLED',vehicle_snapshot=?,wait_seconds=?,cancellation_reason='PASSENGER_NO_SHOW',version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
				t.vehicle(), Math.toIntExact(Math.min(waited, Integer.MAX_VALUE)), id);
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		updates.changed(t.passengerId(), t.driverId());
		safety.end(id);
		event(id, u, "CANCELLED", "Passenger no-show after " + (waited / 60) + " minutes at pickup");
		notifyPassenger(id, t.passengerId(), "NO_SHOW_" + (t.version()+1), "The ride was closed after the passenger did not arrive.");
		return get(id, u);
	}

	private void validateSharedItineraryProgress(Trip trip, String nextStatus) {
		if (trip.sharedGroupId() == null) return;
		String expected=switch(nextStatus) {
			case "EN_ROUTE" -> "PICKUP";
			case "ARRIVED_AT_STOP","CONFIRM_STOP" -> "VIA";
			case "COMPLETED" -> "DROPOFF";
			default -> null;
		};
		if(expected==null)return;
		var next=db.queryForList("SELECT s.trip_id,s.stop_type FROM shared_ride_stops s JOIN trips t ON t.id=s.trip_id WHERE s.group_id=? AND t.status NOT IN ('COMPLETED','CANCELLED') AND ((s.stop_type='PICKUP' AND t.status<>'IN_TRANSIT') OR (s.stop_type='VIA' AND NOT t.via_completed) OR s.stop_type='DROPOFF') ORDER BY s.sequence_no LIMIT 1",trip.sharedGroupId());
		if(next.isEmpty() || ((Number)next.get(0).get("trip_id")).longValue()!=trip.id() || !expected.equals(next.get(0).get("stop_type")))
			throw error(409,"Follow the next stop in the shared itinerary.");
	}

	public FareService.Quote previewRoute(long id, User u, Route r) {
		if (!Set.of("DISPATCHER", "PASSENGER").contains(u.role())) throw error(403, "This account cannot modify ride routes.");
		Trip t = get(id, u);
		if (t.version()!=r.version()) throw error(409,"This trip changed. Refresh and try again.");
		boolean passengerEdit = u.role().equals("PASSENGER");
		if (passengerEdit && (!Objects.equals(t.passengerId(), u.id()) || !"REGULAR".equals(t.rideType())))
			throw error(403, "Only your Regular rides can be modified.");
		if (TERMINAL.contains(t.status()))
			throw error(409, "Completed or cancelled routes cannot be edited.");
		if (Set.of("BOARDING", "IN_TRANSIT").contains(t.status()) && r.pickupId() != t.pickup().id())
			throw error(409, "Pickup cannot change after boarding starts.");
		routeValid(r.pickupId(), r.destinationId(), r.viaId());
		if ((t.viaCompleted() || t.viaArrived()) && !Objects.equals(r.viaId(),t.via().id()))
			throw error(409,"Keep the visited stop when editing the final destination.");
		Double savedLeg=null;
		if(t.viaCompleted() || t.viaArrived())
			savedLeg=db.queryForObject("SELECT fare_first_leg_km FROM trips WHERE id=?",Double.class,id);
		return fares.quote(location(r.pickupId()),location(r.destinationId()),r.viaId()==null?null:location(r.viaId()),t.rideType(),savedLeg);
	}

	public Trip route(long id, User u, Route r) {
		var quote=previewRoute(id,u,r);
		if ((r.expectedCents()!=null && r.expectedCents()!=quote.usdCents()) || (r.expectedXof()!=null && r.expectedXof()!=quote.xofAmount()))
			throw error(409,"Fare changed. Preview the route again before saving.");
		return writes.execute(tx->saveRoute(id,u,r,quote));
	}
	private Trip saveRoute(long id, User u, Route r, FareService.Quote quote) {
		Trip t=lock(id,u,r.version());
		boolean passengerEdit="PASSENGER".equals(u.role());
		String notesColumn=passengerEdit ? "notes" : "dispatch_notes";
		db.update("UPDATE trips SET via_arrived=IF(via_id <=> ?,via_arrived,FALSE),via_completed=IF(via_id <=> ?,via_completed,FALSE),"
			+"pickup_id=?,destination_id=?,via_id=?,"+notesColumn+"=?,fare_cents=?,distance_km=?,fare_rate_cents_per_km=?,"
			+"usd_xof_rate=?,usd_xof_rate_at=?,fare_xof=?,fare_discount_percent=?,fare_first_leg_km=?,eta_minutes=NULL,"
			+"alert_generation=alert_generation+1,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
			r.viaId(),r.viaId(),r.pickupId(),r.destinationId(),r.viaId(),r.notes(),quote.usdCents(),quote.distanceKm(),
			quote.ratePerKmCents(),quote.usdToXof(),quote.rateFetchedAt()==null?null:Timestamp.from(quote.rateFetchedAt()),
			quote.xofAmount(),quote.discountPercent(),quote.firstLegKm(),id);
		if(t.sharedGroupId()!=null) replanGroup(t.sharedGroupId(),null);
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE trip_id=? AND read_at IS NULL", id);
		if (!passengerEdit) notifyPassenger(id, t.passengerId(), "ROUTE_CHANGED_" + (t.version()+1), "Dispatch updated your ride route.");
		updates.changed(t.passengerId(), t.driverId());
		event(id, u, t.status(),
				(passengerEdit ? "Passenger modified ride: " : "Route updated: ") + location(r.pickupId()).name() + " to " + location(r.destinationId()).name()
						+ (r.viaId() == null ? "" : " via " + location(r.viaId()).name())
						+ (r.notes().isBlank() ? "" : ". " + r.notes()));
		return get(id, u);
	}

	@Transactional
	public Trip position(long id, User u, Position p) {
		role(u, "DRIVER");
		var groups=db.query("SELECT shared_group_id FROM trips WHERE id=? FOR UPDATE",(rs,n)->(Long)rs.getObject(1),id);
		if(!groups.isEmpty() && groups.get(0)!=null)
			db.queryForList("SELECT id FROM shared_ride_groups WHERE id=? FOR UPDATE",groups.get(0));
		Trip t = get(id, u);
		if (!Set.of("EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT").contains(t.status()))
			throw error(409, "Start the trip before sharing location.");
		if (!Double.isFinite(p.lat()) || !Double.isFinite(p.lng()))
			throw error(400, "Coordinates must be finite.");
		if(db.queryForList("SELECT id FROM users u WHERE id=? AND "+DriverPresence.ONLINE+" FOR UPDATE",u.id()).isEmpty())
            throw error(409,"Go online with location sharing first.");
        if(!Boolean.TRUE.equals(p.etaOnly()))
            db.update("UPDATE users SET map_lat=?,map_lng=?,map_at=NOW() WHERE id=?",p.lat(),p.lng(),u.id());
        db.update("UPDATE trips SET location_at=CURRENT_TIMESTAMP,eta_minutes=? WHERE id=?",p.etaMinutes(),id);
		updates.changed(t.passengerId(), null);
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
				"SELECT e.id,e.status,e.detail,e.created_at AS createdAt,COALESCE(u.name,'Auto-dispatch') AS actor FROM trip_events e LEFT JOIN users u ON u.id=e.actor_id WHERE trip_id=? ORDER BY e.id",
				id);
	}

	public List<Map<String, Object>> drivers(User u) {
		role(u, "DISPATCHER");
		return db.queryForList(
				FleetDirectory.DRIVERS.all());
	}
}
