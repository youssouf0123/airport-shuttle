package com.airportshuttle;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class FareService {
	public record Quote(double distanceKm, int usdCents, long xofAmount, double usdToXof, String rateSource, Instant rateFetchedAt, int ratePerKmCents, int discountPercent, Double firstLegKm) {}
	public record RoadRoute(List<List<Double>> coordinates, double distanceMeters, double durationSeconds) {}
	private final FxRateService rates;
	private final int ratePerKmCents;
	private final RestClient osrm;
	private final ConcurrentHashMap<String, CachedDistance> distances = new ConcurrentHashMap<>();
	private record CachedDistance(double km, long cachedAt) {}

	public FareService(FxRateService rates, @Value("${shuttle.fare.usd-per-km:1.00}") BigDecimal ratePerKmUsd) {
		this.rates = rates;
		this.ratePerKmCents = ratePerKmUsd.movePointRight(2).intValueExact();
		if (ratePerKmCents <= 0) throw new IllegalArgumentException("Fare per kilometer must be positive.");
		var http = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
		var factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(Duration.ofSeconds(4));
		this.osrm = RestClient.builder().baseUrl("https://router.project-osrm.org").requestFactory(factory).build();
	}

	public Quote quote(TripService.Location pickup, TripService.Location destination) { return quote(pickup, destination, null, "REGULAR"); }

	public Quote quote(TripService.Location pickup, TripService.Location destination, TripService.Location via, String rideType) {
		return quote(pickup,destination,via,rideType,null);
	}

	public Quote quote(TripService.Location pickup, TripService.Location destination, TripService.Location via,
			String rideType, Double savedFirstLeg) {
		Double firstLeg = null;
		if (via != null) firstLeg = savedFirstLeg == null ? routeDistanceKm(pickup,via) : savedFirstLeg;
		double km = via == null ? routeDistanceKm(pickup,destination) : firstLeg + routeDistanceKm(via,destination);
		int baseCents = (int) Math.max(0, Math.round(km * ratePerKmCents));
		int discountPercent = "SHARED".equals(rideType) ? 5 : 0;
		int cents = (int) Math.round(baseCents * (100 - discountPercent) / 100d);
		var rate = rates.current();
		return new Quote(km, cents, Math.round(cents / 100d * rate.usdToXof()), rate.usdToXof(), rate.source(), rate.fetchedAt(), ratePerKmCents, discountPercent, firstLeg);
	}

	public RoadRoute route(List<double[]> points) {
		if (points == null || points.size() < 2 || points.size() > 4)
			throw Auth.error(400, "A route must contain between two and four locations.");
		StringBuilder coordinates = new StringBuilder();
		for (double[] point : points) {
			if (point == null || point.length != 2 || !Double.isFinite(point[0]) || !Double.isFinite(point[1])
					|| Math.abs(point[0]) > 180 || Math.abs(point[1]) > 90)
				throw Auth.error(400, "Route coordinates are invalid.");
			if (!coordinates.isEmpty()) coordinates.append(';');
			coordinates.append(point[0]).append(',').append(point[1]);
		}
		try {
			Map<?, ?> response = osrm.get().uri("/route/v1/driving/" + coordinates + "?overview=full&geometries=geojson")
					.retrieve().body(Map.class);
			if (response == null || !(response.get("routes") instanceof List<?> routes) || routes.isEmpty()
					|| !(routes.get(0) instanceof Map<?, ?> route) || !(route.get("distance") instanceof Number distance)
					|| !(route.get("duration") instanceof Number duration)
					|| !(route.get("geometry") instanceof Map<?, ?> geometry)
					|| !(geometry.get("coordinates") instanceof List<?> rawCoordinates))
				throw new IllegalStateException("Routing response is incomplete.");
			List<List<Double>> result = rawCoordinates.stream().filter(List.class::isInstance).map(List.class::cast)
					.filter(c -> c.size() >= 2 && c.get(0) instanceof Number && c.get(1) instanceof Number)
					.map(c -> List.of(((Number)c.get(0)).doubleValue(), ((Number)c.get(1)).doubleValue())).toList();
			return new RoadRoute(result, distance.doubleValue(), duration.doubleValue());
		} catch (Exception ex) {
			throw Auth.error(503, "Road routing is temporarily unavailable.");
		}
	}

	private double routeDistanceKm(TripService.Location pickup, TripService.Location destination) {
		String key = pickup.id() + ":" + destination.id();
		CachedDistance cached = distances.get(key);
		if (cached != null && System.currentTimeMillis() - cached.cachedAt() < Duration.ofHours(24).toMillis()) return cached.km();
		double straight = haversineKm(pickup.lat(), pickup.lng(), destination.lat(), destination.lng());
		if (straight > 1500) throw Auth.error(400, "Pickup and destination are too far apart for an Airport Shuttle fare.");
		try {
			String coordinates = pickup.lng() + "," + pickup.lat() + ";" + destination.lng() + "," + destination.lat();
			Map<?, ?> response = osrm.get().uri("/route/v1/driving/" + coordinates + "?overview=false").retrieve().body(Map.class);
			if (response != null && "Ok".equals(response.get("code")) && response.get("routes") instanceof List<?> routes
					&& !routes.isEmpty() && routes.get(0) instanceof Map<?, ?> route && route.get("distance") instanceof Number meters)
				return cache(key, Math.max(0.1, meters.doubleValue() / 1000d));
		} catch (Exception ignored) { /* Use a bounded straight-line estimate if OSRM is temporarily unavailable. */ }
		return cache(key, Math.max(0.1, straight * 1.25));
	}

	private double cache(String key, double km) { distances.put(key, new CachedDistance(km, System.currentTimeMillis())); return km; }

	private static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
		double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
		double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
				* Math.sin(dLon / 2) * Math.sin(dLon / 2);
		return 6371.0088 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
	}
}
