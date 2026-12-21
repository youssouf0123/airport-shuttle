package com.airportshuttle;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import java.util.*;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.springframework.web.client.RestClient;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.sql.Timestamp;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.multipart.MultipartFile;
import static com.airportshuttle.Auth.*;
import static com.airportshuttle.TripService.*;

@RestController
@RequestMapping("/api")
public class Api {
	private final TripService trips;
    private final AutoDispatch automation;
	private final FxRateService rates;
	private final JdbcTemplate db;
	private final VehicleCatalogService vehicleCatalog;
	private final TextMessageService textMessages;
	private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
	private final RestClient photon = RestClient.builder().baseUrl("https://photon.komoot.io")
			.defaultHeader("User-Agent", "AirportShuttle/1.0 contact@airport-shuttle.local").build();

	public Api(AutoDispatch automation, TripService trips, JdbcTemplate db, VehicleCatalogService vehicleCatalog,
			TextMessageService textMessages, FxRateService rates) {
		this.rates = rates;
		this.trips = trips;
        this.automation=automation;
		this.db = db;
		this.vehicleCatalog = vehicleCatalog;
		this.textMessages = textMessages;
	}

	public record DriverCreate(@NotBlank @Size(max = 100) String name, @NotBlank @Email @Size(max = 190) String email,
			@NotBlank @Size(max = 30) String phone, @NotBlank @Size(min = 10, max = 72) String password,
			@Size(max = 100) String vehicle, @Size(max = 500) String address) {
	}

	public record DriverUpdate(@NotBlank @Size(max = 100) String name, @NotBlank @Email @Size(max = 190) String email,
			@NotBlank @Size(max = 30) String phone, @Size(max = 100) String vehicle, @Size(max = 500) String address,
			@Size(max = 72) String password) {
	}

	public record VehicleCreate(@Min(1990) @Max(2100) int year, @NotBlank @Size(max = 60) String make,
			@NotBlank @Size(max = 80) String model, @NotBlank @Size(max = 40) String color,
			@NotBlank @Size(max = 20) String doors, @Min(1) @Max(100) int seatbelts, boolean wheelchairRamp,
			@Size(max = 40) String licensePlate, @Size(max = 40) String vin, @Size(max = 120) String engineType,
			@Min(0) @Max(2000000) Integer mileage) {
	}

	public record RouteRequest(List<List<Double>> coordinates) {
	}

	public record DriverShare(@NotNull @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal percent) {
	}

	public record PayoutRequest(@Positive Long driverId, @Positive Long staffId, @NotNull LocalDate from, @NotNull LocalDate to,
			@NotNull @DecimalMin("0.01") @DecimalMax("999999999.99") BigDecimal amount,
			@NotBlank @Size(max = 50) String method, @Pattern(regexp = "USD|XOF") String currency, @Size(max=64) String settlementKey, UUID requestId) {
	}

	public record RatingRequest(@Min(1) @Max(5) int score, @Size(max = 1000) String comment) {
	}

	public record SeriesBooking(@NotBlank String kind, @NotBlank String frequency,
			@NotEmpty @Size(max = 30) List<@NotNull @Valid Booking> bookings) {
	}

	public record SharedRideRequest(@NotNull @Size(min = 2, max = 8) List<@Min(1) Long> tripIds,
			@Min(1) long driverId, @Min(0) @Max(120) Integer maxDetourMinutes, @Size(max=36) String previewKey) {
	}

	public record NotificationPreference(@NotNull Boolean smsEnabled) {
	}

	public record PaymentPreference(@Pattern(regexp = "ORANGE_MONEY|WAVE|MOOV_MONEY") String provider,
			@Size(max = 30) String phone) {
	}

	private volatile boolean ready;

	@org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
	void ready() { ready = true; }

	@GetMapping("/health")
	public Map<String, String> health() {
		if (!ready) throw error(503, "Service is starting.");
		try {
			db.queryForObject("SELECT 1", Integer.class);
		} catch (org.springframework.dao.DataAccessException unavailable) {
			throw error(503, "Database unavailable.");
		}
		return Map.of("status", "ok");
	}

	@GetMapping("/notifications/preferences")
	public Map<String, Object> notificationPreferences(HttpServletRequest request) {
		User current = user(request);
		boolean sms = db.query("SELECT sms_enabled FROM notification_preferences WHERE user_id=?",
				rs -> rs.next() && rs.getBoolean(1), current.id());
		return Map.of("smsEnabled", sms, "smsConfigured", textMessages.configured());
	}

	@PutMapping("/notifications/preferences")
	public Map<String, Boolean> updateNotificationPreferences(@Valid @RequestBody NotificationPreference preference,
			HttpServletRequest request) {
		User current = user(request);
		if (preference.smsEnabled() && blank(current.phone()).isBlank())
			throw error(400, "Add a phone number to your profile before enabling SMS alerts.");
		db.update(
				"INSERT INTO notification_preferences(user_id,sms_enabled) VALUES(?,?) ON DUPLICATE KEY UPDATE sms_enabled=VALUES(sms_enabled)",
				current.id(), preference.smsEnabled());
		return Map.of("smsEnabled", preference.smsEnabled());
	}

	@GetMapping("/payment/preference")
	public Map<String, Object> paymentPreference(HttpServletRequest request) {
		User current = user(request);
		role(current, "PASSENGER");
		List<Map<String, Object>> rows = db.queryForList(
				"SELECT provider,orange_phone AS orangePhone,wave_phone AS wavePhone,moov_phone AS moovPhone FROM passenger_payment_preferences WHERE user_id=?",
				current.id());
		if (rows.isEmpty())
			return Map.of("provider", "", "orangePhone", "", "wavePhone", "", "moovPhone", "");
		return rows.get(0);
	}

	@PutMapping("/payment/preference")
	@Transactional
	public Map<String, Object> updatePaymentPreference(@Valid @RequestBody PaymentPreference preference,
			HttpServletRequest request) {
		User current = user(request);
		role(current, "PASSENGER");
		if (preference.provider() == null || preference.provider().isBlank())
			throw error(400, "Choose a payment method.");
		String phone = preference.phone() == null ? "" : preference.phone().trim();
		db.update(
				"INSERT INTO passenger_payment_preferences(user_id,provider,phone,orange_phone,wave_phone,moov_phone) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE provider=VALUES(provider),phone=VALUES(phone),orange_phone=IF(VALUES(provider)='ORANGE_MONEY',VALUES(phone),orange_phone),wave_phone=IF(VALUES(provider)='WAVE',VALUES(phone),wave_phone),moov_phone=IF(VALUES(provider)='MOOV_MONEY',VALUES(phone),moov_phone)",
				current.id(), preference.provider(), phone, preference.provider().equals("ORANGE_MONEY") ? phone : "",
				preference.provider().equals("WAVE") ? phone : "",
				preference.provider().equals("MOOV_MONEY") ? phone : "");
		return paymentPreference(request);
	}

	@GetMapping("/vehicle-reference")
	public Map<String, Object> vehicleReference(@RequestParam(required = false) Integer year,
			@RequestParam(required = false) String make, @RequestParam(required = false) String model) {
		return Map.of("years", vehicleCatalog.years(), "makes", vehicleCatalog.makes(year), "models",
				year != null && make != null && !make.isBlank() ? vehicleCatalog.models(year, make) : List.of(),
				"engineTypes",
				year != null && make != null && model != null && !model.isBlank()
						? vehicleCatalog.engines(year, make, model)
						: List.of());
	}

	@GetMapping("/locations")
	public List<Location> locations() {
		return trips.locations();
	}

	@GetMapping("/places/search")
	public List<Map<String, Object>> searchPlaces(@RequestParam String q) {
		if (q == null || q.trim().length() < 2)
			return List.of();
		Map<?, ?> response = photon
				.get().uri(uri -> uri.path("/api").queryParam("q", q.trim()).queryParam("limit", 8)
						.queryParam("lang", "en").queryParam("bbox", "-8.15,12.45,-7.75,12.75").build())
				.retrieve().body(Map.class);
		if (response == null || !(response.get("features") instanceof List<?> features))
			return List.of();
		List<Map<String, Object>> results = new ArrayList<>();
		for (Object item : features) {
			if (!(item instanceof Map<?, ?> feature) || !(feature.get("geometry") instanceof Map<?, ?> geometry)
					|| !(geometry.get("coordinates") instanceof List<?> coordinates) || coordinates.size() < 2)
				continue;
			Map<?, ?> props = feature.get("properties") instanceof Map<?, ?> p ? p : Map.of();
			Object rawName = props.get("name");
			String name = rawName == null ? q.trim() : String.valueOf(rawName);
			String detail = String.join(", ", Stream.of(props.get("street"), props.get("city"), props.get("country"))
					.filter(Objects::nonNull).map(String::valueOf).filter(s -> !s.isBlank()).toList());
			results.add(Map.of("name", name, "detail", detail, "lat", ((Number) coordinates.get(1)).doubleValue(),
					"lng", ((Number) coordinates.get(0)).doubleValue(), "airport",
					name.toLowerCase(Locale.ROOT).contains("airport")
							|| name.toLowerCase(Locale.ROOT).contains("aéroport")));
		}
		return results;
	}

	@PostMapping("/locations/resolve")
	public Location resolve(@RequestBody Map<String, Object> input, HttpServletRequest r) {
		role(user(r), "PASSENGER", "DISPATCHER");
		if (!(input.get("lat") instanceof Number latitude) || !(input.get("lng") instanceof Number longitude))
			throw error(400, "Choose a location from the search results.");
		double lat = latitude.doubleValue(), lng = longitude.doubleValue();
		if (!Double.isFinite(lat) || !Double.isFinite(lng) || lat < 12.45 || lat > 12.75 || lng < -8.15 || lng > -7.75)
			throw error(400, "Choose a location within Bamako.");
		Map<?, ?> reverse;
		try {
			reverse = photon.get().uri(uri -> uri.path("/reverse").queryParam("lat", lat).queryParam("lon", lng)
					.queryParam("lang", "en").build()).retrieve().body(Map.class);
		} catch (Exception ex) {
			throw error(503, "Location verification is temporarily unavailable. Please try again.");
		}
		if (reverse == null || !(reverse.get("features") instanceof List<?> features) || features.isEmpty()
				|| !(features.get(0) instanceof Map<?, ?> feature)
				|| !(feature.get("properties") instanceof Map<?, ?> props))
			throw error(400, "This location could not be verified. Choose another search result.");
		Object rawName = props.get("name");
		if (rawName == null || String.valueOf(rawName).isBlank())
			throw error(400, "Choose a named location from search results.");
		String name = String.valueOf(rawName);
		String detail = String.join(", ", Stream.of(props.get("street"), props.get("city"), props.get("country"))
				.filter(Objects::nonNull).map(String::valueOf).filter(s -> !s.isBlank()).toList());
		List<Location> existing = trips.locations();
		boolean airport = existing.stream().filter(Location::airport).anyMatch(place -> Math
				.hypot((place.lat() - lat) * 111.0, (place.lng() - lng) * 111.0 * Math.cos(Math.toRadians(lat))) < 1.0);
		return existing.stream().filter(l -> Math.abs(l.lat() - lat) < .0001 && Math.abs(l.lng() - lng) < .0001)
				.findFirst().orElseGet(() -> {
					var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
					db.update(connection -> {
						var insert = connection.prepareStatement(
								"INSERT INTO locations(name,detail,lat,lng,airport) VALUES(?,?,?,?,?)",
								java.sql.Statement.RETURN_GENERATED_KEYS);
						insert.setString(1, name);
						insert.setString(2, detail);
						insert.setDouble(3, lat);
						insert.setDouble(4, lng);
						insert.setBoolean(5, airport);
						return insert;
					}, keys);
					long id = Objects.requireNonNull(keys.getKey()).longValue();
					trips.invalidateLocationCache();
					return db.queryForObject("SELECT * FROM locations WHERE id=?", (row, index) ->
							new Location(id, row.getString("name"), row.getString("detail"),
									row.getDouble("lat"), row.getDouble("lng"), row.getBoolean("airport")), id);
				});
	}

	@PostMapping("/route")
	public FareService.RoadRoute route(@Valid @RequestBody RouteRequest request, HttpServletRequest r) {
		user(r);
		if (request == null || request.coordinates() == null)
			throw error(400, "Route coordinates are required.");
		List<double[]> points = request.coordinates().stream().map(point -> {
			if (point == null || point.size() != 2 || point.get(0) == null || point.get(1) == null)
				return new double[0];
			return new double[] { point.get(0), point.get(1) };
		}).toList();
		return trips.route(points);
	}

	@GetMapping("/trips")
	public List<Trip> list(HttpServletRequest r) {
		return trips.list(user(r));
	}

    public record AutoAssignSetting(@NotNull Boolean enabled) {}

    @PutMapping("/trips/auto-assign")
    public void setAutoAssign(@Valid @RequestBody AutoAssignSetting input, HttpServletRequest request) {
        role(user(request),"DISPATCHER");
        db.update("UPDATE app_settings SET setting_value=? WHERE setting_key='auto_dispatch'",input.enabled()?"1":"0");
        request.setAttribute("audit.target","auto-assign="+input.enabled());
        trips.dispatchSettingChanged();
    }

	@GetMapping("/trips/queue")
	public DispatcherQueuePage dispatcherTripQueue(@RequestParam(defaultValue = "active") String status,
			@RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, HttpServletRequest r) {
		return trips.dispatcherQueue(user(r), status, search, page, size);
	}

	@GetMapping("/shared-rides/candidates")
	public SharedCandidatePage sharedRideCandidates(@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, HttpServletRequest r) {
		return trips.sharedRideCandidates(user(r), page, size);
	}

	@GetMapping("/fares/quote")
	public FareService.Quote fareQuote(@RequestParam long pickupId, @RequestParam long destinationId,
			@RequestParam(defaultValue = "REGULAR") String rideType, HttpServletRequest r) {
		return trips.fareQuote(user(r), pickupId, destinationId, rideType);
	}

	@PostMapping("/trips/{id}/rating")
	public Map<String, Object> rateTrip(@PathVariable long id, @Valid @RequestBody RatingRequest rating,
			HttpServletRequest r) {
		User passenger = user(r);
		role(passenger, "PASSENGER");
		Trip trip = trips.get(id, passenger);
		if (!"COMPLETED".equals(trip.status()) || trip.driverId() == null)
			throw error(409, "Only a completed ride with a driver can be rated.");
		try {
			db.update("INSERT INTO trip_ratings(trip_id,passenger_id,driver_id,score,comment) VALUES(?,?,?,?,?)", id,
					passenger.id(), trip.driverId(), rating.score(),
					rating.comment() == null ? "" : rating.comment().trim());
		} catch (org.springframework.dao.DuplicateKeyException ex) {
			throw error(409, "You have already rated this ride.");
		}
		return Map.of("ok", true, "score", rating.score());
	}

	@GetMapping("/earnings/settings")
	public Map<String, Object> driverShare(HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		return Map.of("percent", driverSharePercent() == null ? "" : driverSharePercent());
	}

	@PutMapping("/earnings/settings")
	public Map<String, Object> updateDriverShare(@Valid @RequestBody DriverShare setting, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		db.update(
				"INSERT INTO app_settings(setting_key,setting_value) VALUES('driver_share_percent',?) ON DUPLICATE KEY UPDATE setting_value=VALUES(setting_value)",
				setting.percent().stripTrailingZeros().toPlainString());
		return Map.of("percent", setting.percent());
	}

	// All report windows include both selected calendar days in Bamako.
	private static String reportRange(LocalDate from, LocalDate to, List<Object> args) {
		String range = "";
		if (from != null) {
			range += " AND %1$s>=?";
			args.add(ReportDates.start(from));
		}
		if (to != null) {
			range += " AND %1$s<?";
			args.add(ReportDates.after(to));
		}
		return range;
	}

	@GetMapping("/earnings/driver")
	public Map<String, Object> driverEarnings(@RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, HttpServletRequest r) {
		User driver = user(r);
		role(driver, "DRIVER");
		if (from != null && to != null && from.isAfter(to)) throw error(400, "Start date must be on or before end date.");
		List<Object> args = new ArrayList<>(List.of(driver.id()));
		String dates = reportRange(from, to, args);
		long rides = db.queryForObject("SELECT COUNT(*) FROM trips WHERE driver_id=? AND status='COMPLETED'"
				+ dates.formatted("completed_at"), Long.class, args.toArray());
		String payouts = " FROM driver_payouts p WHERE p.driver_id=?" + dates.formatted("p.paid_at");
		Map<String,Object> paid = db.queryForMap("""
				SELECT COUNT(*) AS records, COALESCE(SUM(IF(currency='USD',amount_units,0)),0) AS paidUsd,
				       IF(COUNT(*)=COUNT(driver_amount_xof),COALESCE(SUM(driver_amount_xof),0),NULL) AS paidXof
				""" + payouts, args.toArray());
		long payoutCount = ((Number)paid.get("records")).longValue();
		int safeSize = Set.of(5,10,20).contains(size) ? size : 5;
		int safePage = (int)Math.min(Math.max(0,page), Math.max(0,payoutCount-1)/safeSize);
		args.add(safeSize);
		args.add((long)safePage*safeSize);
		Map<String, Object> result = new HashMap<>();
		result.put("payouts",db.queryForList("""
				SELECT p.id,p.period_from AS periodFrom,p.period_to AS periodTo,p.amount_units AS amount,
				       p.driver_amount_xof AS amountXof,p.currency,p.method,
				       COALESCE(NULLIF(p.reference,''),p.generated_reference,'') AS reference,p.paid_at AS paidAt
				""" + payouts + " ORDER BY p.paid_at DESC,p.id DESC LIMIT ? OFFSET ?", args.toArray()));
		result.put("payoutPage",safePage);result.put("payoutSize",safeSize);result.put("payoutTotal",payoutCount);
		result.put("payoutPages",(int)((payoutCount+safeSize-1)/safeSize));
		result.put("completedRides", rides);
		result.put("paidUsdUnits", paid.get("paidUsd"));
		result.put("paidXofUnits", paid.get("paidXof"));
		return result;
	}

	@GetMapping("/earnings/dispatcher")
	public Map<String, Object> dispatcherEarnings(@RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "") String search,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "5") int size,
			HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		if (from != null && to != null && from.isAfter(to))
			throw error(400, "Start date must be on or before end date.");
		int safePage = Math.max(0, page), safeSize = Set.of(5, 10, 20).contains(size) ? size : 5;
		String driverFilter = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
		String roster = """
				WHERE u.role='DRIVER' AND (u.active OR u.blocked
				 OR EXISTS(SELECT 1 FROM trips t WHERE t.driver_id=u.id AND t.status='COMPLETED')
				 OR EXISTS(SELECT 1 FROM driver_payouts p WHERE p.driver_id=u.id))
				""";
		String countSql = "SELECT COUNT(*) FROM users u " + roster
				+ (driverFilter.isEmpty() ? "" : " AND LOWER(u.name) LIKE ?");
		long total = driverFilter.isEmpty() ? db.queryForObject(countSql, Long.class)
				: db.queryForObject(countSql, Long.class, "%" + driverFilter + "%");
		List<Object> args = new ArrayList<>();
		String rideDates = reportRange(from,to,args).formatted("completed_at");
		String payDates = reportRange(from,to,args).formatted("paid_at");
		StringBuilder sql = new StringBuilder("""
				SELECT u.id AS driverId,u.name AS driverName,COALESCE(t.completedRides,0) AS completedRides,
				       COALESCE(t.grossCents,0) AS grossCents,COALESCE(t.grossXof,0) AS grossXof,
				       COALESCE(rt.averageRating,0) AS averageRating,COALESCE(rt.ratingCount,0) AS ratingCount,
				       COALESCE(p.paidUsdUnits,0) AS paidUsdUnits,
				       IF(p.incomplete>0,NULL,COALESCE(p.paidXofUnits,0)) AS paidXofUnits
				FROM users u LEFT JOIN (
				  SELECT driver_id,COUNT(*) completedRides,SUM(fare_cents) grossCents,SUM(fare_xof) grossXof
				  FROM trips WHERE status='COMPLETED' %s GROUP BY driver_id
				) t ON t.driver_id=u.id
				LEFT JOIN (SELECT driver_id,AVG(score) averageRating,COUNT(*) ratingCount
				           FROM trip_ratings GROUP BY driver_id) rt ON rt.driver_id=u.id
				LEFT JOIN (
				  SELECT driver_id,SUM(IF(currency='USD',amount_units,0)) paidUsdUnits,
				         SUM(driver_amount_xof) paidXofUnits,COUNT(*)-COUNT(driver_amount_xof) incomplete
				  FROM driver_payouts WHERE driver_id IS NOT NULL %s GROUP BY driver_id
				) p ON p.driver_id=u.id
				""".formatted(rideDates,payDates) + roster);
		if (!driverFilter.isEmpty()) {
			sql.append(" AND LOWER(u.name) LIKE ?");
			args.add("%" + driverFilter + "%");
		}
		sql.append(" ORDER BY grossCents DESC,u.name,u.id LIMIT ? OFFSET ?");
		args.add(safeSize);
		args.add((long) safePage * safeSize);
		List<Map<String, Object>> drivers = db.queryForList(sql.toString(), args.toArray());
		return Map.of("drivers", drivers, "page", safePage, "size", safeSize, "totalElements", total, "totalPages",
				(int) Math.min(Integer.MAX_VALUE, (total + safeSize - 1) / safeSize));
	}

	@GetMapping("/earnings/payouts")
	public Map<String, Object> payouts(@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, @RequestParam(defaultValue = "") String search,
			@RequestParam(defaultValue = "") String recipientType,
			@RequestParam(defaultValue = "") String driverId, @RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		if (from != null && to != null && from.isAfter(to))
			throw error(400, "Start date must be on or before end date.");
		int safePage = Math.max(0, page), safeSize = Set.of(5, 10, 20).contains(size) ? size : 5;
		StringBuilder where = new StringBuilder(" WHERE 1=1");
		List<Object> args = new ArrayList<>();
		switch (recipientType) {
			case "STAFF" -> where.append(" AND p.staff_id IS NOT NULL");
			case "DRIVER" -> where.append(" AND p.driver_id IS NOT NULL");
			case "" -> { }
			default -> throw error(400, "Invalid recipient type.");
		}
		if (driverId != null && !driverId.isBlank()) {
			try {
				args.add(Long.parseLong(driverId));
			} catch (NumberFormatException ex) {
				throw error(400, "Invalid driver filter.");
			}
			where.append(" AND p.driver_id=?");
		}
		where.append(reportRange(from,to,args).formatted("p.paid_at"));
		String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
		if (!q.isEmpty()) {
			where.append(" AND LOWER(CONCAT_WS(' ',u.name,s.first_name,s.last_name,p.method,p.reference,p.generated_reference)) LIKE ?");
			args.add("%" + q + "%");
		}
		String joins = " FROM driver_payouts p LEFT JOIN users u ON u.id=p.driver_id LEFT JOIN staff_members s ON s.id=p.staff_id" + where;
		long total = db.queryForObject("SELECT COUNT(*)" + joins, Long.class, args.toArray());
		List<Object> pageArgs = new ArrayList<>(args);
		pageArgs.add(safeSize);
		pageArgs.add((long) safePage * safeSize);
		List<Map<String, Object>> content = db.queryForList(
				"SELECT p.id,p.driver_id AS driverId,u.name AS driverName,p.staff_id AS staffId,"
						+ "IF(p.staff_id IS NULL,'DRIVER','STAFF') AS recipientType,"
						+ "COALESCE(u.name,CONCAT_WS(' ',s.first_name,s.last_name)) AS recipientName,p.period_from AS fromDate,p.period_to AS toDate,p.amount_units AS amountUnits,p.currency,p.method,COALESCE(NULLIF(p.reference,''),p.generated_reference,'') AS reference,p.paid_at AS paidAt"
						+ joins + " ORDER BY p.paid_at DESC,p.id DESC LIMIT ? OFFSET ?",
				pageArgs.toArray());
		return Map.of("content", content, "page", safePage, "size", safeSize, "totalElements", total, "totalPages",
				(int) Math.min(Integer.MAX_VALUE, (total + safeSize - 1) / safeSize));
	}

	private String settlementKey(List<Long> ids) {
		return UUID.nameUUIDFromBytes(ids.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
	}
	@GetMapping("/earnings/payouts/preview")
	public Map<String,Object> payoutPreview(@RequestParam long driverId,@RequestParam LocalDate from,@RequestParam LocalDate to,HttpServletRequest r) {
		role(user(r),"DISPATCHER");
		var ids=db.queryForList("SELECT t.id FROM trips t WHERE t.driver_id=? AND t.status='COMPLETED' AND t.completed_at>=? AND t.completed_at<? AND NOT EXISTS(SELECT 1 FROM driver_payout_items i WHERE i.trip_id=t.id) ORDER BY t.completed_at,t.id",Long.class,driverId,ReportDates.start(from),ReportDates.after(to));
		return Map.of("rides",ids.size(),"key",settlementKey(ids));
	}
	private long payoutCfa(long units, String currency) {
		if ("XOF".equals(currency)) return units;
		var rate = rates.current();
		if (rate.fetchedAt() == null || rate.usdToXof() <= 0)
			throw error(409, "A saved exchange rate is required for a dollar payout.");
		return BigDecimal.valueOf(units,2).multiply(BigDecimal.valueOf(rate.usdToXof()))
				.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
	}

	private String payoutReference() {
		String generatedReference;
		do {
			generatedReference = "AS-PAYOUT-"
					+ UUID.randomUUID().toString().replace("-", "").substring(0, 24).toUpperCase(Locale.ROOT);
		} while (db.queryForObject("SELECT COUNT(*) FROM driver_payouts WHERE reference=? OR generated_reference=?",
				Integer.class, generatedReference, generatedReference) > 0);
		return generatedReference;
	}

	private Map<String,Object> recordStaffPayout(PayoutRequest payout, long actor) {
		if (payout.currency() == null || payout.settlementKey() != null)
			throw error(400, "Choose a currency for the staff payout and omit ride settlement.");
		if (db.queryForList("SELECT id FROM staff_members WHERE id=? AND active=true FOR UPDATE",
				Long.class, payout.staffId()).isEmpty())
			throw error(409, "Choose an active staff member.");
		if (db.queryForObject("SELECT COUNT(*) FROM driver_payouts WHERE staff_id=? AND period_from=? AND period_to=?",
				Integer.class, payout.staffId(), payout.from(), payout.to()) > 0)
			throw error(409, "This staff member already has a payout for this period.");
		boolean usd = "USD".equals(payout.currency());
		long units;
		try {
			units = payout.amount().movePointRight(usd ? 2 : 0).longValueExact();
		} catch (ArithmeticException e) {
			throw error(400, "Use whole CFA or up to two decimal places for dollars.");
		}
		long cfa = payoutCfa(units,payout.currency());
		String reference = payoutReference();
		db.update("""
			INSERT INTO driver_payouts(staff_id,staff_amount_xof,period_from,period_to,amount_units,
			                          currency,method,generated_reference,recorded_by)
			VALUES(?,?,?,?,?,?,?,?,?)
			""", payout.staffId(), cfa, payout.from(), payout.to(), units, payout.currency(),
				payout.method().trim(), reference, actor);
		return Map.of("id", db.queryForObject("SELECT LAST_INSERT_ID()", Long.class),
				"amount", units, "currency", payout.currency(), "reference", reference);
	}

	@PostMapping("/earnings/payouts")
	@Transactional
	public Map<String, Object> recordPayout(@Valid @RequestBody PayoutRequest payout, HttpServletRequest r) {
		User dispatcher = user(r);
		role(dispatcher, "DISPATCHER");
		r.setAttribute("audit.target",(payout.driverId()==null?"staff "+payout.staffId():"driver "+payout.driverId())+" "+payout.amount()+" "+payout.currency());
        if (payout.from().isAfter(payout.to()))
			throw error(400, "Payout start date must be on or before its end date.");
		if ((payout.driverId() == null) == (payout.staffId() == null))
			throw error(400, "Choose exactly one driver or staff member.");
		// Old clients still have the settlement and period constraints.
		if (payout.requestId() == null) return createPayout(payout, dispatcher);
		String key = payout.requestId().toString();
		byte[] details = Arrays.asList(payout.driverId(), payout.staffId(), payout.from(), payout.to(),
				payout.amount().stripTrailingZeros(), payout.currency(), payout.settlementKey(),
				payout.method().trim()).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
		db.update("""
			INSERT INTO payout_requests(recorded_by,request_id,details) VALUES(?,?,?)
			ON DUPLICATE KEY UPDATE request_id=request_id
			""", dispatcher.id(), key, details);
		var saved = db.queryForMap("SELECT details,payout_id FROM payout_requests WHERE recorded_by=? AND request_id=? FOR UPDATE",
				dispatcher.id(), key);
		if (!Arrays.equals(details,(byte[])saved.get("details")))
			throw error(409,"This request already recorded a different payout.");
		if (saved.get("payout_id") != null) {
			var result = db.queryForMap("""
				SELECT id,amount_units AS amount,currency,generated_reference AS reference,
				       (SELECT COUNT(*) FROM driver_payout_items WHERE payout_id=p.id) AS rides
				FROM driver_payouts p WHERE id=?
				""", saved.get("payout_id"));
			if (payout.staffId() != null) result.remove("rides");
			return result;
		}
		var result = createPayout(payout, dispatcher);
		db.update("UPDATE payout_requests SET payout_id=? WHERE recorded_by=? AND request_id=?",
				result.get("id"), dispatcher.id(), key);
		return result;
	}

	private Map<String,Object> createPayout(PayoutRequest payout, User dispatcher) {
		if (payout.staffId() != null)
			return recordStaffPayout(payout, dispatcher.id());
		if (db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND role='DRIVER'", Integer.class,
				payout.driverId()) == 0)
			throw error(404, "Driver not found.");
		String currency = payout.currency() == null ? "USD" : payout.currency();
		List<Map<String, Object>> rows = db.queryForList(
				"SELECT t.id,t.fare_cents,t.fare_xof FROM trips t WHERE t.driver_id=? AND t.status='COMPLETED' AND t.completed_at>=? AND t.completed_at<? AND NOT EXISTS(SELECT 1 FROM driver_payout_items i WHERE i.trip_id=t.id) ORDER BY t.completed_at,t.id FOR UPDATE",
				payout.driverId(), ReportDates.start(payout.from()),
				ReportDates.after(payout.to()));
		if (rows.isEmpty())
			throw error(409, "There are no unpaid completed rides in this date range.");
		if(!settlementKey(rows.stream().map(row->((Number)row.get("id")).longValue()).toList()).equals(payout.settlementKey()))
			throw error(409,"Review the current rides before recording this period payout.");
		long amountUnits = currency.equals("XOF")
				? payout.amount().setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
				: payout.amount().movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact();
		if (amountUnits <= 0)
			throw error(400, "Payment amount must be greater than zero in the selected currency.");
		long grossTotal = rows.stream()
				.mapToLong(row -> currency.equals("XOF") ? ((Number) row.get("fare_xof")).longValue()
						: ((Number) row.get("fare_cents")).longValue())
				.sum();
		if (grossTotal <= 0)
			throw error(409, "The selected completed rides have no payable fare.");
		String generatedReference = payoutReference();
		db.update(
				"INSERT INTO driver_payouts(driver_id,period_from,period_to,amount_units,currency,method,reference,generated_reference,recorded_by,driver_amount_xof) VALUES(?,?,?,?,?,?,?,?,?,?)",
				payout.driverId(), payout.from(), payout.to(), amountUnits, currency, payout.method(), "", generatedReference,
				dispatcher.id(), payoutCfa(amountUnits,currency));
		long payoutId = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		List<Object[]> allocations = new ArrayList<>();
		long allocated = 0;
		for (int i = 0; i < rows.size(); i++) {
			Map<String, Object> row = rows.get(i);
			long gross = currency.equals("XOF") ? ((Number) row.get("fare_xof")).longValue()
					: ((Number) row.get("fare_cents")).longValue();
			long earned = i == rows.size() - 1 ? amountUnits - allocated
					: BigDecimal.valueOf(amountUnits).multiply(BigDecimal.valueOf(gross))
							.divide(BigDecimal.valueOf(grossTotal), 0, java.math.RoundingMode.DOWN).longValue();
			allocated += earned;
			allocations.add(new Object[]{payoutId, row.get("id"), gross, earned});
		}
		db.batchUpdate("INSERT INTO driver_payout_items(payout_id,trip_id,gross_units,earned_units) VALUES(?,?,?,?)", allocations);
		return Map.of("id", payoutId, "amount", amountUnits, "currency", currency, "reference", generatedReference,
				"rides", rows.size());
	}

	private BigDecimal driverSharePercent() {
		List<String> values = db.query(
				"SELECT setting_value FROM app_settings WHERE setting_key='driver_share_percent'",
				(rs, n) -> rs.getString(1));
		return values.isEmpty() ? null : new BigDecimal(values.get(0));
	}

	@GetMapping("/history/dispatcher")
	public HistoryPage dispatcherHistory(@RequestParam(defaultValue = "DRIVER") String party,
			@RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "COMPLETED") String status,
			@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "5") int size,
			HttpServletRequest r) {
		return trips.dispatcherHistory(user(r), party.toUpperCase(Locale.ROOT), search, status, from, to, page, size);
	}

	@GetMapping("/history/driver")
	public HistoryPage driverHistory(@RequestParam(defaultValue = "") String search,
			@RequestParam(defaultValue = "COMPLETED") String status, @RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, HttpServletRequest r) {
		return trips.driverHistory(user(r), search, status, from, to, page, size);
	}

	@GetMapping("/history/passenger")
	public HistoryPage passengerHistory(@RequestParam(defaultValue = "") String search,
			@RequestParam(defaultValue = "COMPLETED") String status, @RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "5") int size, HttpServletRequest r) {
		return trips.passengerHistory(user(r), search, status, from, to, page, size);
	}

	@GetMapping("/trips/{id}")
	public Trip get(@PathVariable long id, HttpServletRequest r) {
		return trips.get(id, user(r));
	}

	@PutMapping(value = "/auth/profile/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Map<String, Boolean> uploadProfilePhoto(@RequestParam("file") MultipartFile file, HttpServletRequest r)
			throws java.io.IOException {
		Auth.User current = user(r);
		if (file == null || file.isEmpty() || file.getSize() > 5L * 1024 * 1024)
			throw error(400, "Choose a profile photo up to 5 MB.");
		String contentType = file.getContentType();
		byte[] content = file.getBytes();
		if (!validProfilePhoto(contentType, content))
			throw error(400, "Profile photos must be JPEG, PNG, or WebP images.");
		db.update("INSERT INTO profile_photos(user_id,content_type,content,updated_at) VALUES(?,?,?,CURRENT_TIMESTAMP) "
				+ "ON DUPLICATE KEY UPDATE content_type=VALUES(content_type),content=VALUES(content),updated_at=CURRENT_TIMESTAMP",
				current.id(), contentType, content);
		return Map.of("saved", true);
	}

	@GetMapping("/auth/profile/photo")
	public ResponseEntity<byte[]> ownProfilePhoto(HttpServletRequest r) {
		return profilePhoto(user(r).id());
	}

	@DeleteMapping("/auth/profile/photo")
	public Map<String, Boolean> deleteProfilePhoto(HttpServletRequest r) {
		db.update("DELETE FROM profile_photos WHERE user_id=?", user(r).id());
		return Map.of("deleted", true);
	}

	@GetMapping("/trips/{id}/driver-photo")
	public ResponseEntity<byte[]> assignedDriverPhoto(@PathVariable long id, HttpServletRequest r) {
		Auth.User current = user(r);
		return profilePhoto(tripPhotoOwner(id, current, true));
	}

	@GetMapping("/trips/{id}/passenger-photo")
	public ResponseEntity<byte[]> assignedPassengerPhoto(@PathVariable long id, HttpServletRequest r) {
		Auth.User current = user(r);
		return profilePhoto(tripPhotoOwner(id, current, false));
	}

	private long tripPhotoOwner(long tripId, Auth.User current, boolean driverPhoto) {
		Map<String, Object> trip = db.query("SELECT passenger_id,driver_id,status FROM trips WHERE id=?", (rs, row) -> {
			Map<String, Object> result = new HashMap<>();
			result.put("passengerId", rs.getLong("passenger_id"));
			result.put("driverId", rs.getObject("driver_id"));
			result.put("status", rs.getString("status"));
			return result;
		}, tripId).stream().findFirst().orElseThrow(() -> error(404, "Trip not found."));
		String status = (String) trip.get("status");
		if (!List.of("ACCEPTED", "EN_ROUTE", "ARRIVING", "BOARDING", "IN_TRANSIT").contains(status))
			throw error(404, "Profile photos are available after the driver accepts the trip.");
		long passengerId = ((Number) trip.get("passengerId")).longValue();
		Object rawDriverId = trip.get("driverId");
		if (rawDriverId == null)
			throw error(404, "Trip has no assigned driver.");
		long driverId = ((Number) rawDriverId).longValue();
		if (driverPhoto && current.role().equals("PASSENGER") && current.id() == passengerId)
			return driverId;
		if (!driverPhoto && current.role().equals("DRIVER") && current.id() == driverId)
			return passengerId;
		throw error(403, "This trip photo is not available to your account.");
	}

	private boolean validProfilePhoto(String contentType, byte[] bytes) {
		if (contentType == null || bytes.length < 8)
			return false;
		return switch (contentType.toLowerCase(Locale.ROOT)) {
		case "image/jpeg" -> (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
		case "image/png" -> (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
		case "image/webp" -> bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F'
				&& bytes[3] == 'F' && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
		default -> false;
		};
	}

	private ResponseEntity<byte[]> profilePhoto(long userId) {
		Map<String, Object> photo = db
				.query("SELECT content_type,content FROM profile_photos WHERE user_id=?",
						(rs, row) -> Map.<String, Object>of("contentType", rs.getString("content_type"), "content",
								rs.getBytes("content")),
						userId)
				.stream().findFirst().orElseThrow(() -> error(404, "No profile photo uploaded."));
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.parseMediaType((String) photo.get("contentType")));
		headers.setCacheControl(CacheControl.noCache().cachePrivate());
		return new ResponseEntity<>((byte[]) photo.get("content"), headers, HttpStatus.OK);
	}

	@PostMapping("/trips")
	public Trip book(@Valid @RequestBody Booking b, HttpServletRequest r) {
		var trip=trips.book(user(r), b);
        r.setAttribute("audit.target","trip "+trip.id());
        return trip;
	}

	@PostMapping("/trips/{id}/cash")
    public Trip cash(@PathVariable long id,@Valid @RequestBody TripService.CashReceipt cash,HttpServletRequest r){
        return trips.collect(id,user(r),cash);
    }

    @PostMapping("/trips/series")
	public List<Trip> bookSeries(@Valid @RequestBody SeriesBooking request, HttpServletRequest r) {
		var rides=trips.bookSeries(user(r), request.bookings(), request.kind().toUpperCase(Locale.ROOT),
				request.frequency().toUpperCase(Locale.ROOT));
        r.setAttribute("audit.target","trips "+rides.stream().map(Trip::id).toList());
        return rides;
	}

	@PostMapping("/shared-rides/preview")
	public Map<String,Object> previewGroup(@Valid @RequestBody SharedRideRequest request,HttpServletRequest r){
		return trips.sharedGroup(user(r),request.tripIds(),request.driverId(),request.maxDetourMinutes()==null?15:request.maxDetourMinutes(),true,null);
	}

	@PostMapping("/shared-rides")
	public Map<String, Object> createSharedRides(@Valid @RequestBody SharedRideRequest request, HttpServletRequest r) {
		return trips.sharedGroup(user(r),request.tripIds(),request.driverId(),request.maxDetourMinutes()==null?15:request.maxDetourMinutes(),false,request.previewKey());
	}

	@GetMapping("/trips/{id}/shared-itinerary")
	public List<Map<String, Object>> sharedRideItinerary(@PathVariable long id, HttpServletRequest r) {
		return trips.sharedItinerary(id, user(r));
	}

	@PutMapping("/trips/{id}/assignment")
	public Trip assign(@PathVariable long id, @Valid @RequestBody Assign a, HttpServletRequest r) {
		return trips.assign(id, user(r), a);
	}

	@PutMapping("/trips/{id}/status")
	public Trip status(@PathVariable long id, @Valid @RequestBody Status s, HttpServletRequest r) {
		User actor=user(r);
        if ("ACCEPTED".equals(s.status()) && "DRIVER".equals(actor.role()))
            automation.beforeAccept(id,actor.id());
        return trips.status(id, actor, s);
	}

	@GetMapping("/trips/{id}/assignment-options")
	public List<AssignmentOption> assignmentOptions(@PathVariable long id, HttpServletRequest r) {
		return trips.assignmentOptions(id, user(r));
	}

	@PutMapping("/trips/{id}/no-show")
	public Trip reportNoShow(@PathVariable long id, @RequestBody Map<String, Integer> input, HttpServletRequest r) {
		Integer version = input.get("version");
		if (version == null || version < 0)
			throw error(400, "A current trip version is required.");
		return trips.reportNoShow(id, user(r), version);
	}

	@PostMapping("/trips/{id}/route/preview")
	public FareService.Quote previewRoute(@PathVariable long id,@Valid @RequestBody Route route,HttpServletRequest r) {return trips.previewRoute(id,user(r),route);}

	@PutMapping("/trips/{id}/route")
	public Trip route(@PathVariable long id, @Valid @RequestBody Route route, HttpServletRequest r) {
		return trips.route(id, user(r), route);
	}

	@PutMapping("/trips/{id}/location")
	public Trip position(@PathVariable long id, @Valid @RequestBody Position p, HttpServletRequest r) {
		return trips.position(id, user(r), p);
	}

	@GetMapping("/trips/{id}/events")
	public List<Map<String, Object>> events(@PathVariable long id, HttpServletRequest r) {
		return trips.events(id, user(r));
	}

	@GetMapping("/drivers")
	public List<Map<String, Object>> drivers(HttpServletRequest r,@RequestParam(defaultValue="false") boolean summary) {
        if(summary) {
            role(user(r),"DISPATCHER");
            return db.queryForList("""
                SELECT u.id,u.name,u.vehicle_id AS vehicleId,v.display_label AS vehicle,
                       IF(%s AND %s,1,0) AS onDuty
                FROM users u LEFT JOIN vehicles v ON u.vehicle_id=v.id AND v.active=true
                WHERE u.role='DRIVER' AND u.active=true AND u.blocked=false ORDER BY u.name,u.id
                """.formatted(DriverPresence.ONLINE,FleetValidity.CURRENT));
        }
		return trips.drivers(user(r));
	}

	@PostMapping("/drivers")
	public Map<String, Object> createDriver(@Valid @RequestBody DriverCreate input, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		String email = input.email().trim().toLowerCase(Locale.ROOT);
		try {
			db.update(
					"INSERT INTO users(name,email,phone,password_hash,role,vehicle,address) VALUES(?,?,?,?,'DRIVER',?,?)",
					input.name().trim(), email, input.phone().trim(), passwordEncoder.encode(input.password()),
					input.vehicle() == null ? "" : input.vehicle().trim(), blank(input.address()));
		} catch (org.springframework.dao.DuplicateKeyException ex) {
			throw error(409, "An account with this email already exists.");
		}
		long id = db.queryForObject("SELECT id FROM users WHERE email=? AND role='DRIVER'", Long.class, email);
		r.setAttribute("audit.target","driver "+id);
        return driver(id);
	}

	@PostMapping(value = "/drivers/{id}/license", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Map<String, Boolean> uploadDriverLicense(@PathVariable long id, @RequestParam LocalDate expires, @RequestParam("file") MultipartFile file,
			HttpServletRequest r) throws java.io.IOException {
		role(user(r), "DISPATCHER");
		ensureActiveDriver(id);
		if (file == null || file.isEmpty() || file.getSize() > 10L * 1024 * 1024)
			throw error(400, "Choose a driver license file up to 10 MB.");
		String contentType = file.getContentType();
		byte[] content = file.getBytes();
		if (!validDocumentFile(contentType, content))
			throw error(400, "Driver license must be a PDF, JPEG, or PNG file.");
		String originalName = file.getOriginalFilename() == null ? "driver-license" : file.getOriginalFilename();
		String fileName = originalName.replace('\\', '/');
		fileName = fileName.substring(fileName.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_");
		if (fileName.length() > 180)
			fileName = fileName.substring(fileName.length() - 180);
		db.update(
				"INSERT INTO driver_documents(driver_id,file_name,content_type,file_size,content,expires_on,updated_at) VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP) "
						+ "ON DUPLICATE KEY UPDATE file_name=VALUES(file_name),content_type=VALUES(content_type),file_size=VALUES(file_size),content=VALUES(content),expires_on=VALUES(expires_on),updated_at=CURRENT_TIMESTAMP",
				id, fileName, contentType, content.length, content, expires);
		return Map.of("uploaded", true);
	}

	@GetMapping("/drivers/{id}/license")
	public ResponseEntity<byte[]> driverLicense(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		return driverLicenseResponse(id, false);
	}

	@GetMapping("/drivers/{id}/license/preview")
	public ResponseEntity<byte[]> driverLicensePreview(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		return driverLicenseResponse(id, true);
	}

	@GetMapping("/drivers/{id}/profile.pdf")
	public ResponseEntity<byte[]> driverProfilePdf(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		Map<String, Object> driver = activeDriverProfile(id);
		List<String> lines = new ArrayList<>(List.of("Name: " + driver.get("name"), "Email: " + driver.get("email"),
				"Phone: " + driver.get("phone"), "Address: " + driver.get("address"),
				"Vehicle: " + (driver.get("vehicleLabel") == null ? "Not assigned" : driver.get("vehicleLabel")),
				"Driver license: "
						+ (driver.get("licenseFileName") != null ? driver.get("licenseFileName") : "Not uploaded")));
		return pdfResponse(ProfilePdf.create("DRIVER PROFILE", lines), "driver-" + id + "-profile.pdf");
	}

	@GetMapping("/vehicles")
	public List<Map<String, Object>> vehicles(HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		return db.queryForList(
				FleetDirectory.VEHICLES.all());
	}

	@PostMapping("/vehicles")
	@Transactional
	public Map<String, Object> createVehicle(@Valid @RequestBody VehicleCreate input, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		db.update(
				"INSERT INTO vehicles(vehicle_year,make,model,color,doors,seatbelts,wheelchair_ramp,license_plate,vin,engine_type,mileage) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
				input.year(), input.make().trim(), input.model().trim(), input.color().trim(), input.doors().trim(),
				input.seatbelts(), input.wheelchairRamp(), blank(input.licensePlate()), blank(input.vin()),
				blank(input.engineType()), input.mileage());
		long id = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		r.setAttribute("audit.target","vehicle "+id);
        return vehicle(id);
	}

	@PutMapping("/vehicles/{id}")
	@Transactional
	public Map<String, Object> updateVehicle(@PathVariable long id, @Valid @RequestBody VehicleCreate input,
			HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        lockIdleVehicle(id);
		db.update(
				"UPDATE vehicles SET vehicle_year=?,make=?,model=?,color=?,doors=?,seatbelts=?,wheelchair_ramp=?,license_plate=?,vin=?,engine_type=?,mileage=? WHERE id=? AND active=true",
				input.year(), input.make().trim(), input.model().trim(), input.color().trim(), input.doors().trim(),
				input.seatbelts(), input.wheelchairRamp(), blank(input.licensePlate()), blank(input.vin()),
				blank(input.engineType()), input.mileage(), id);
		db.update("UPDATE users u JOIN vehicles v ON v.id=u.vehicle_id SET u.vehicle=v.display_label WHERE v.id=?", id);
		return vehicle(id);
	}

	@PostMapping(value = "/vehicles/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Map<String, Boolean> uploadVehicleDocument(@PathVariable long id, @RequestParam MultipartFile file,
			@RequestParam String description, @RequestParam UUID requestId,
            @RequestParam(defaultValue="false") boolean insurance,
            @RequestParam(required=false) LocalDate expires, HttpServletRequest request)
			throws java.io.IOException {
		User actor = user(request);
		role(actor, "DISPATCHER");
		if (insurance && expires==null) throw error(400,"Enter the insurance expiration date.");
        if (description.isBlank() || description.length() > 300)
			throw error(400, "Enter a document description of up to 300 characters.");
		if (file.isEmpty() || file.getSize() > 10L * 1024 * 1024)
			throw error(400, "Choose a non-empty document up to 10 MB.");
		byte[] content = file.getBytes();
		String type = file.getContentType();
		if (!validDocumentFile(type, content))
			throw error(400, "Choose a PDF, JPEG or PNG document.");
		String name = Objects.toString(file.getOriginalFilename(), "document").replace('\\','/');
		name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._ -]", "_");
		String ext = switch (type.toLowerCase(Locale.ROOT)) {
			case "application/pdf" -> ".pdf";
			case "image/png" -> ".png";
			default -> ".jpg";
		};
		name = name.replaceFirst("[.][^.]*$", "").trim();
		name = (name.isBlank() ? "document" : name.substring(0, Math.min(name.length(), 175))) + ext;
		if (db.queryForObject("SELECT COUNT(*) FROM vehicles WHERE id=? AND active=true", Integer.class, id)==0)
			throw error(404, "Vehicle not found.");
		db.update("""
			INSERT INTO vehicle_documents(vehicle_id,uploaded_by,request_id,description,file_name,content_type,content,is_insurance,expires_on)
			VALUES(?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id
			""", id, actor.id(), requestId.toString(), description.trim(), name, type, content, insurance, expires);
		return Map.of("uploaded", true);
	}

	@GetMapping("/vehicles/{id}/documents")
	public List<Map<String,Object>> vehicleDocuments(@PathVariable long id,
			@RequestParam(defaultValue="0") long before, HttpServletRequest request) {
		role(user(request), "DISPATCHER");
		return db.queryForList("""
			SELECT d.id,d.description,d.file_name AS fileName,d.is_insurance AS insurance,d.expires_on AS expires
			FROM vehicle_documents d JOIN vehicles v ON v.id=d.vehicle_id
			WHERE v.id=? AND v.active=true AND d.id<? ORDER BY d.id DESC LIMIT 11
			""", id, before > 0 ? before : Long.MAX_VALUE);
	}

	@GetMapping("/vehicles/{id}/documents/{documentId}")
	public ResponseEntity<byte[]> vehicleDocument(@PathVariable long id, @PathVariable long documentId,
			HttpServletRequest request) {
		role(user(request), "DISPATCHER");
		return db.query("""
			SELECT d.content,d.file_name,d.content_type FROM vehicle_documents d
			JOIN vehicles v ON v.id=d.vehicle_id WHERE v.id=? AND v.active=true AND d.id=?
			""", (rs, row) -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
				.header("X-Content-Type-Options", "nosniff")
				.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(rs.getString("file_name")).build().toString())
				.contentType(MediaType.parseMediaType(rs.getString("content_type")))
				.body(rs.getBytes("content")), id, documentId)
			.stream().findFirst().orElseThrow(() -> error(404, "Vehicle document not found."));
	}

	@GetMapping("/vehicles/{id}/profile.pdf")
	public ResponseEntity<byte[]> vehicleProfilePdf(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		Map<String, Object> vehicle = db.query(
				"SELECT v.id,v.vehicle_year AS year,v.make,v.model,v.color,v.doors,v.seatbelts,v.wheelchair_ramp AS wheelchairRamp,v.license_plate AS licensePlate,v.vin,v.engine_type AS engineType,v.mileage,v.active,u.name AS driverName,u.phone AS driverPhone,u.email AS driverEmail "
						+ "FROM vehicles v LEFT JOIN users u ON u.vehicle_id=v.id AND u.role='DRIVER' AND u.active=true WHERE v.id=? AND v.active=true",
				(rs, row) -> {
					Map<String, Object> result = new LinkedHashMap<>();
					for (String column : List.of("id", "year", "make", "model", "color", "doors", "seatbelts",
							"wheelchairRamp", "licensePlate", "vin", "engineType", "mileage", "active", "driverName",
							"driverPhone", "driverEmail"))
						result.put(column, rs.getObject(column));
					return result;
				}, id).stream().findFirst().orElseThrow(() -> error(404, "Vehicle not found."));
		List<String> lines = new ArrayList<>(List.of("Year: " + vehicle.get("year"), "Make: " + vehicle.get("make"),
				"Model: " + vehicle.get("model"),
				"Engine type: " + (vehicle.get("engineType") == null ? "Not specified" : vehicle.get("engineType")),
				"Color: " + vehicle.get("color"), "Doors: " + vehicle.get("doors"),
				"Seatbelts: " + vehicle.get("seatbelts"),
				"Wheelchair ramp: " + Boolean.TRUE.equals(vehicle.get("wheelchairRamp")),
				"License plate: "
						+ (vehicle.get("licensePlate") == null ? "Not specified" : vehicle.get("licensePlate")),
				"VIN: " + (vehicle.get("vin") == null ? "Not specified" : vehicle.get("vin")),
				"Mileage: " + (vehicle.get("mileage") == null ? "Not specified" : vehicle.get("mileage")),
				"Assigned driver: " + (vehicle.get("driverName") == null ? "Not assigned" : vehicle.get("driverName")),
				"Driver phone: " + (vehicle.get("driverPhone") == null ? "Not provided" : vehicle.get("driverPhone")),
				"Driver email: " + (vehicle.get("driverEmail") == null ? "Not provided" : vehicle.get("driverEmail"))));
		return pdfResponse(ProfilePdf.create("VEHICLE PROFILE", lines), "vehicle-" + id + "-profile.pdf");
	}

	private Map<String, Object> vehicle(long id) {
		return db.queryForMap(
				"SELECT v.id,v.vehicle_year AS year,v.make,v.model,v.color,v.doors,v.seatbelts,v.wheelchair_ramp AS wheelchairRamp,v.license_plate AS licensePlate,v.vin,v.engine_type AS engineType,v.mileage,v.active,u.id AS driverId,u.name AS driverName,u.phone AS driverPhone FROM vehicles v LEFT JOIN users u ON u.vehicle_id=v.id AND u.role='DRIVER' WHERE v.id=?",
				id);
	}

	private String blank(String value) {
		return value == null ? null : value.trim();
	}

	@PutMapping("/drivers/{id}")
	@Transactional
	public Map<String, Object> updateDriver(@PathVariable long id, @Valid @RequestBody DriverUpdate input,
			HttpServletRequest r) {
		role(user(r), "DISPATCHER");
		if (input.password() != null && !input.password().isBlank() && input.password().length() < 10)
			throw error(400, "Driver passwords must be at least 10 characters.");
		if (db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND role='DRIVER' AND active=true", Integer.class,
				id) == 0)
			throw error(404, "Driver not found.");
		String email = input.email().trim().toLowerCase(Locale.ROOT);
		try {
			db.update(
					"UPDATE users SET name=?,email=?,phone=?,address=? WHERE id=? AND role='DRIVER' AND active=true",
					input.name().trim(), email, input.phone().trim(),
					blank(input.address()), id);
			if (input.password() != null && !input.password().isBlank())
				db.update("UPDATE users SET password_hash=? WHERE id=? AND role='DRIVER' AND active=true",
						passwordEncoder.encode(input.password()), id);
		} catch (org.springframework.dao.DuplicateKeyException ex) {
			throw error(409, "An account with this email already exists.");
		}
		return driver(id);
	}

	@PutMapping("/drivers/{id}/status")
	@Transactional
	public Map<String, Object> setDriverStatus(@PathVariable long id, @RequestBody Map<String, Boolean> body,
			HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        db.queryForList("SELECT id FROM users WHERE id=? AND role='DRIVER' FOR UPDATE",id);
		Boolean active = body.get("active");
		if (active == null)
			throw error(400, "Driver status is required.");
		if (db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND role='DRIVER'", Integer.class, id) == 0)
			throw error(404, "Driver not found.");
		if (!active && db.queryForObject(
				"SELECT COUNT(*) FROM trips WHERE driver_id=? AND status NOT IN ('COMPLETED','CANCELLED')",
				Integer.class, id) > 0)
			throw error(409, "This driver has an active trip and cannot be blocked.");
		db.update("UPDATE users SET active=?,blocked=?,duty='OFFLINE',map_lat=NULL,map_lng=NULL,map_at=NULL WHERE id=? AND role='DRIVER'", active, !active, id);
		return Map.of("ok", true, "active", active);
	}

	@DeleteMapping("/drivers/{id}")
	@Transactional
	public Map<String, Boolean> deleteDriver(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        db.queryForList("SELECT id FROM users WHERE id=? AND role='DRIVER' FOR UPDATE",id);
		if (db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND role='DRIVER' AND active=true", Integer.class,
				id) == 0)
			throw error(404, "Driver not found.");
		if (db.queryForObject(
				"SELECT COUNT(*) FROM trips WHERE driver_id=? AND status NOT IN ('COMPLETED','CANCELLED')",
				Integer.class, id) > 0)
			throw error(409, "This driver has an active trip and cannot be removed.");
		db.update("UPDATE users SET active=false,blocked=false,duty='OFFLINE',map_lat=NULL,map_lng=NULL,map_at=NULL,vehicle_id=NULL,vehicle='' WHERE id=? AND role='DRIVER'",
				id);
		return Map.of("ok", true);
	}

	private Map<String, Object> driver(long id) {
		return db.queryForMap(
				"SELECT u.id,u.name,u.email,u.phone,u.address,u.role,v.display_label AS vehicle,u.active,u.seats,u.luggage_capacity AS luggageCapacity,u.vehicle_id AS vehicleId,v.display_label AS vehicleLabel,EXISTS(SELECT 1 FROM driver_documents dd WHERE dd.driver_id=u.id) AS hasLicenseDocument,(SELECT file_name FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseFileName,(SELECT content_type FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseContentType FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.id=? AND u.role='DRIVER' AND (u.active=true OR u.blocked=true)",
				id);
	}

	private Map<String, Object> activeDriverProfile(long id) {
		if (db.queryForObject(
				"SELECT COUNT(*) FROM users WHERE id=? AND role='DRIVER' AND (active=true OR blocked=true)",
				Integer.class, id) == 0)
			throw error(404, "Driver not found.");
		return driver(id);
	}

	private void ensureActiveDriver(long id) {
		activeDriverProfile(id);
	}

	private boolean validDocumentFile(String contentType, byte[] bytes) {
		if (contentType == null || bytes.length < 5)
			return false;
		return switch (contentType.toLowerCase(Locale.ROOT)) {
		case "application/pdf" ->
			bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
		case "image/jpeg" ->
			bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8 && (bytes[2] & 0xff) == 0xff;
		case "image/png" ->
			bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G';
		default -> false;
		};
	}

	private ResponseEntity<byte[]> driverLicenseResponse(long id, boolean inline) {
		ensureActiveDriver(id);
		Map<String, Object> document = db
				.query("SELECT file_name,content_type,content FROM driver_documents WHERE driver_id=?",
						(rs, row) -> Map.<String, Object>of("fileName", rs.getString("file_name"), "contentType",
								rs.getString("content_type"), "content", rs.getBytes("content")),
						id)
				.stream().findFirst().orElseThrow(() -> error(404, "Driver license not found."));
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.parseMediaType((String) document.get("contentType")));
		headers.setContentDisposition(ContentDisposition.builder(inline ? "inline" : "attachment")
				.filename((String) document.get("fileName")).build());
		return new ResponseEntity<>((byte[]) document.get("content"), headers, HttpStatus.OK);
	}

	private ResponseEntity<byte[]> pdfResponse(byte[] pdf, String filename) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_PDF);
		headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
		return new ResponseEntity<>(pdf, headers, HttpStatus.OK);
	}

	private void requireIdleDriver(long driverId) {
        if(db.queryForObject("SELECT COUNT(*) FROM trips WHERE driver_id=? AND status NOT IN ('COMPLETED','CANCELLED')",Integer.class,driverId)>0)
            throw error(409,"Finish or release assigned rides before changing this vehicle.");
    }

    private void lockIdleVehicle(long vehicleId) {
        if(db.queryForList("SELECT id FROM vehicles WHERE id=? AND active=true FOR UPDATE",Long.class,vehicleId).isEmpty())
            throw error(404,"Vehicle not found.");
        for(Long driver:db.queryForList("SELECT id FROM users WHERE vehicle_id=? FOR UPDATE",Long.class,vehicleId))
            requireIdleDriver(driver);
    }

    @DeleteMapping("/vehicles/{id}")
	@Transactional
	public Map<String, Boolean> deleteVehicle(@PathVariable long id, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        lockIdleVehicle(id);
		db.update("UPDATE users SET vehicle_id=NULL,vehicle='' WHERE vehicle_id=?", id);
		db.update("UPDATE vehicles SET active=false WHERE id=?", id);
		return Map.of("ok", true);
	}

	@PostMapping("/vehicles/{vehicleId}/assignDriver/{driverId}")
	@Transactional
	public Map<String, Object> assignDriver(@PathVariable long vehicleId, @PathVariable long driverId,
			HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        lockIdleVehicle(vehicleId);
        if(Boolean.TRUE.equals(db.queryForObject("SELECT "+FleetValidity.insurance("?")+"<UTC_DATE()",Boolean.class,vehicleId)))
            throw error(409,"Vehicle insurance expired. Renew the policy or choose another vehicle.");
		if (db.queryForList("SELECT id FROM users WHERE id=? AND role='DRIVER' AND active=true FOR UPDATE", Long.class, driverId).isEmpty())
			throw error(404, "Driver not found.");
		requireIdleDriver(driverId);
        db.update("UPDATE users SET vehicle_id=NULL,vehicle='' WHERE vehicle_id=?", vehicleId);
		db.update(
				"UPDATE users u JOIN vehicles v ON v.id=? SET u.vehicle_id=v.id,u.vehicle=v.display_label WHERE u.id=? AND u.role='DRIVER' AND u.active=true",
				vehicleId, driverId);
		return vehicle(vehicleId);
	}

	@DeleteMapping("/vehicles/{vehicleId}/driver")
	@Transactional
	public Map<String, Object> unassignDriver(@PathVariable long vehicleId, HttpServletRequest r) {
		role(user(r), "DISPATCHER");
        lockIdleVehicle(vehicleId);
		db.update("UPDATE users SET vehicle_id=NULL,vehicle='' WHERE vehicle_id=?", vehicleId);
		return vehicle(vehicleId);
	}

	@GetMapping("/trips/passenger-live")
	public Map<String,Object> passengerLive(HttpServletRequest request) {
		User passenger = user(request);
		role(passenger,"PASSENGER");
		return Map.of("trips",trips.list(passenger),"notices",notifications(request));
	}

	@GetMapping("/notifications")
	public List<Map<String, Object>> notifications(HttpServletRequest r) {
		return db.queryForList(
				"SELECT id,trip_id AS tripId,message,created_at AS createdAt,read_at AS readAt FROM notifications WHERE user_id=? ORDER BY id DESC LIMIT 100",
				user(r).id());
	}

	@PutMapping("/notifications/{id}/read")
	public Map<String, Boolean> read(@PathVariable long id, HttpServletRequest r) {
		db.update("UPDATE notifications SET read_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=?", id, user(r).id());
		return Map.of("ok", true);
	}

	@GetMapping("/trips/{id}/receipt")
	public ResponseEntity<byte[]> receipt(@PathVariable long id, @RequestParam(defaultValue = "en") String language,
			HttpServletRequest r) {
		User viewer = user(r);
		role(viewer, "PASSENGER", "DISPATCHER");
		Trip t = trips.get(id, viewer);
		if (!t.status().equals("COMPLETED"))
			throw error(409, "Receipts are available after completion.");
		boolean fr = "fr".equalsIgnoreCase(language);
		var totals=db.queryForMap("SELECT COALESCE(SUM(CASE WHEN kind='PAYMENT' THEN amount_xof ELSE 0 END),0) paid,COALESCE(SUM(CASE WHEN kind='REFUND' THEN amount_xof ELSE 0 END),0) refunded FROM trip_transactions WHERE trip_id=? AND status='CONFIRMED'",id);
		byte[] pdf = ReceiptPdf.create(t,fr,((Number)totals.get("paid")).longValue(),((Number)totals.get("refunded")).longValue());
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=airport-shuttle-" + id + "-receipt.pdf")
				.contentType(MediaType.APPLICATION_PDF).body(pdf);
	}
}
