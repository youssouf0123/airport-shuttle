package com.airportshuttle;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class Auth {
	public record User(long id, String name, String email, String phone, String role, String vehicle, int seats,
			int luggageCapacity, String dispatchAccess) implements java.io.Serializable {
		private static final long serialVersionUID = 1L;
	}

	public record Login(@NotBlank @Email @Size(max = 190) String email, @NotBlank @Size(max = 72) String password) {
	}

	public record Register(@NotBlank @Size(max = 100) String name, @NotBlank @Email @Size(max = 190) String email,
			@Size(max = 30) String phone, @NotBlank @Size(min = 10, max = 72) String password) {
	}

	public record ProfileUpdate(@NotBlank @Size(max = 100) String name, @NotBlank @Email @Size(max = 190) String email,
			@NotBlank @Size(max = 30) String phone, String password) {
	}
	public record EmailRequest(@NotBlank @Email @Size(max=190) String email) {}
	public record ResetRequest(@NotBlank String token, @NotBlank @Size(min = 10, max = 72) String password,
			@NotBlank @Size(min = 10, max = 72) String confirmPassword) {
	}
	public record RegistrationResult(User user,boolean verificationRequired) {}

	private final JdbcTemplate db;
	private final TripUpdates updates;
	private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
	private final ObjectProvider<JavaMailSender> mailSender;
	private final SecureRandom secureRandom = new SecureRandom();
	@Value("${app.email.enabled:false}") private boolean emailEnabled;
	@Value("${app.public-url:http://localhost:4200}") private String publicUrl;
	@Value("${app.public-url.passenger:${app.public-url:http://localhost:4200}}") private String passengerPublicUrl;
	@Value("${app.public-url.dispatcher:${app.public-url:http://localhost:4201}}") private String dispatcherPublicUrl;
	@Value("${app.public-url.driver:${app.public-url:http://localhost:4202}}") private String driverPublicUrl;
	@Value("${app.mail.from:no-reply@airport-shuttle.local}") private String fromAddress;

	public Auth(JdbcTemplate db,ObjectProvider<JavaMailSender> mailSender,TripUpdates updates) {
		this.updates=updates;
		this.db = db;
		this.mailSender=mailSender;
	}

	public static User user(HttpServletRequest request) {
		var session = request.getSession(false);
		String workspace = request.getHeader("X-Shuttle-Role");
		if (workspace == null && request.getMethod().equals("GET"))
			workspace = request.getParameter("workspace");
		String key = workspace == null ? "user" : "user:" + workspace;
		if (session == null || !(session.getAttribute(key) instanceof User))
			throw error(401, "Please sign in.");
		return (User) session.getAttribute(key);
	}

	public static void role(User user, String... roles) {
		if (!Arrays.asList(roles).contains(user.role()))
			throw error(403, "This action is not available for your account.");
	}

	public static ResponseStatusException error(int status, String message) {
		return new ResponseStatusException(HttpStatus.valueOf(status), message);
	}

	User find(long id) {
		return db.queryForObject("SELECT u.id,u.name,u.email,u.phone,u.role,v.display_label AS vehicle,u.seats,u.luggage_capacity,u.dispatch_access FROM users u LEFT JOIN vehicles v ON u.vehicle_id=v.id AND v.active=true WHERE u.id=?",
				(r, n) -> new User(r.getLong("id"), r.getString("name"), r.getString("email"), r.getString("phone"),
						r.getString("role"), r.getString("vehicle"), r.getInt("seats"), r.getInt("luggage_capacity"),r.getString("dispatch_access")),
				id);
	}

	@PostMapping("/login")
	public User login(@Valid @RequestBody Login input, HttpServletRequest request) {
		String requestedRole = request.getHeader("X-Shuttle-Role");
			var rows = requestedRole == null
				? db.queryForList("SELECT id,password_hash,email_verified FROM users WHERE email=? AND active=true ORDER BY role",
						input.email().trim().toLowerCase(Locale.ROOT))
				: db.queryForList("SELECT id,password_hash,email_verified FROM users WHERE email=? AND role=? AND active=true",
						input.email().trim().toLowerCase(Locale.ROOT), requestedRole);
		String hash = rows.isEmpty() ? "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
				: (String) rows.get(0).get("password_hash");
		if (!encoder.matches(input.password(), hash) || rows.isEmpty())
			throw error(401, "Email or password is incorrect.");
		if (emailEnabled && !Boolean.TRUE.equals(rows.get(0).get("email_verified"))) throw error(403,"Please verify your email before signing in.");
		User user = find(((Number) rows.get(0).get("id")).longValue());
		if (request.getHeader("X-Shuttle-Role") != null && !user.role().equals(request.getHeader("X-Shuttle-Role")))
			throw error(403, "This account belongs to the " + user.role().toLowerCase(Locale.ROOT)
					+ " workspace. Use the matching link below.");
		establish(request, user);
		return user;
	}

	@PostMapping("/register")
	public Object register(@Valid @RequestBody Register input, HttpServletRequest request) {
		String email = input.email().trim().toLowerCase(Locale.ROOT);
		try {
			db.update("INSERT INTO users(name,email,phone,password_hash,role,email_verified) VALUES(?,?,?,?,'PASSENGER',?)",
					input.name().trim(), email, input.phone() == null ? null : input.phone().trim(),
					encoder.encode(input.password()),!emailEnabled);
		} catch (org.springframework.dao.DuplicateKeyException ex) {
			throw error(409, "An account with this email already exists.");
		}
			User user = find(db.queryForObject("SELECT id FROM users WHERE email=? AND role='PASSENGER'", Long.class, email));
		if(emailEnabled){sendActionEmail(user,"VERIFY_EMAIL","Verify your Airport Shuttle email", "Open this link to verify your email address: "+publicUrl+"/?verifyEmail="+newToken(user.id(),"VERIFY_EMAIL"));return new RegistrationResult(null,true);}
		establish(request, user);
		return user;
	}

	@PostMapping("/password-reset/request")
	public Map<String, Boolean> requestPasswordReset(@Valid @RequestBody EmailRequest input,
			HttpServletRequest request) {
		String role = request.getHeader("X-Shuttle-Role");
		if (role == null || !Set.of("PASSENGER", "DISPATCHER", "DRIVER").contains(role))
			throw error(400, "Choose a valid account workspace.");
		String email = input.email().trim().toLowerCase(Locale.ROOT);
		List<Long> matches = db.query("SELECT id FROM users WHERE email=? AND role=? AND active=true",
				(rs, n) -> rs.getLong(1), email, role);
		if (emailEnabled && !matches.isEmpty()) {
			long id = matches.get(0);
			String token = newToken(id, "PASSWORD_RESET");
			User recipient = find(id);
			String appUrl = switch (role) {
			case "PASSENGER" -> passengerPublicUrl;
			case "DISPATCHER" -> dispatcherPublicUrl;
			default -> driverPublicUrl;
			};
			String resetUrl = appUrl.replaceAll("/+$", "") + "/?resetToken=" + token;
			sendActionEmail(recipient, "PASSWORD_RESET", "Reset your Airport Shuttle password",
					"Open this link to choose a new password. It expires in 30 minutes:\n" + resetUrl);
		}
		return Map.of("accepted", true, "deliveryConfigured", emailEnabled);
	}

	@PostMapping("/password-reset/complete")
	@Transactional
	public Map<String, Boolean> completePasswordReset(@Valid @RequestBody ResetRequest input) {
		if (!input.password().equals(input.confirmPassword()))
			throw error(400, "Passwords do not match.");
		long userId = consumeToken(input.token(), "PASSWORD_RESET");
		if (db.update("UPDATE users SET password_hash=? WHERE id=? AND active=true", encoder.encode(input.password()), userId) != 1)
			throw error(400, "This link is invalid or expired.");
		return Map.of("updated", true);
	}

	@GetMapping("/verify-email")
	public Map<String,Boolean> verifyEmail(@RequestParam String token){long userId=consumeToken(token,"VERIFY_EMAIL");db.update("UPDATE users SET email_verified=true WHERE id=?",userId);return Map.of("verified",true);}

	private String newToken(long userId,String purpose){
		byte[] bytes=new byte[32];secureRandom.nextBytes(bytes);String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		db.update("INSERT INTO auth_action_tokens(token_hash,user_id,purpose,expires_at) VALUES(?,?,?,?)",sha256(token),userId,purpose,Timestamp.from(Instant.now().plusSeconds(purpose.equals("VERIFY_EMAIL")?86400:1800)));return token;
	}
	private long consumeToken(String token,String purpose){
		if(token==null||token.length()<32||token.length()>100)throw error(400,"This link is invalid or expired.");String hash=sha256(token);
		List<Long> ids=db.query("SELECT user_id FROM auth_action_tokens WHERE token_hash=? AND purpose=? AND consumed_at IS NULL AND expires_at>CURRENT_TIMESTAMP",(rs,n)->rs.getLong(1),hash,purpose);
		if(ids.isEmpty())throw error(400,"This link is invalid or expired.");int updated=db.update("UPDATE auth_action_tokens SET consumed_at=CURRENT_TIMESTAMP WHERE token_hash=? AND consumed_at IS NULL",hash);if(updated!=1)throw error(400,"This link is invalid or expired.");return ids.get(0);
	}
	private String sha256(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
	private void sendActionEmail(User user,String purpose,String subject,String body){
		JavaMailSender sender=mailSender.getIfAvailable();if(sender==null)throw error(503,"Email delivery is not configured. Ask the administrator to configure email.");SimpleMailMessage message=new SimpleMailMessage();message.setFrom(fromAddress);message.setTo(user.email());message.setSubject(subject);message.setText(body);sender.send(message);
	}

	private void establish(HttpServletRequest request, User user) {
		var session = request.getSession(true);
		request.changeSessionId();
		session.setAttribute("user:" + user.role(), user);
		session.setAttribute("user", user);
	}

	@GetMapping("/me")
	public User me(HttpServletRequest request) {
		User current=user(request);
		return current.role().equals("DISPATCHER") ? find(current.id()) : current;
	}

	@PutMapping("/profile")
	public User profile(@Valid @RequestBody ProfileUpdate input, HttpServletRequest request) {
		User current = user(request);
		String name = input.name().trim(), email = input.email().trim().toLowerCase(Locale.ROOT);
		if (input.password() != null && !input.password().isBlank()
				&& (input.password().length() < 10 || input.password().length() > 72))
			throw error(400, "Password must be between 10 and 72 characters.");
		try {
			if (input.password() == null || input.password().isBlank())
				db.update("UPDATE users SET name=?,email=?,phone=? WHERE id=?", name, email, input.phone().trim(),
						current.id());
			else
				db.update("UPDATE users SET name=?,email=?,phone=?,password_hash=? WHERE id=?", name, email,
						input.phone().trim(), encoder.encode(input.password()), current.id());
		} catch (org.springframework.dao.DuplicateKeyException ex) {
			throw error(409, "An account with this email already exists.");
		}
		User updated = find(current.id());
		var session = request.getSession(false);
		session.setAttribute("user:" + updated.role(), updated);
		session.setAttribute("user", updated);
		return updated;
	}

	@PostMapping("/logout")
	public Map<String, Boolean> logout(HttpServletRequest request) {
		var session = request.getSession(false);
		if (session != null) {
			User u = user(request);
            db.update("DELETE FROM mobile_devices WHERE user_id=? AND session_hash=SHA2(?,256)",u.id(),session.getId());
            if ("DRIVER".equals(u.role())) {
                db.update("DELETE FROM mobile_location_grants WHERE driver_id=?",u.id());
                db.update("UPDATE users SET duty='OFFLINE',"+DriverPresence.CLEAR+" WHERE id=?",u.id());
                updates.dutyChanged();
            }
			session.removeAttribute("user:" + u.role());
			if (session.getAttribute("user") instanceof User last && last.role().equals(u.role()))
				session.removeAttribute("user");
			if (Collections.list(session.getAttributeNames()).stream().noneMatch(key -> key.startsWith("user:")))
				session.invalidate();
		}
		return Map.of("ok", true);
	}

	@Configuration
	static class Security implements WebMvcConfigurer {
		private final JdbcTemplate db;

		Security(JdbcTemplate db) {
			this.db = db;
		}

		@Value("${app.cors.allowed-origins:}")
		String allowedOrigins;

		@Override
		public void addCorsMappings(CorsRegistry registry) {
			if (allowedOrigins == null || allowedOrigins.isBlank())
				return;
			registry.addMapping("/api/**")
					.allowedOrigins(Arrays.stream(allowedOrigins.split(",")).map(String::trim).filter(s -> !s.isBlank())
							.toArray(String[]::new))
					.allowedMethods("GET", "HEAD", "OPTIONS", "POST", "PUT", "DELETE").allowedHeaders("*")
					.allowCredentials(true).maxAge(3600);
		}

		@Override
		public void addInterceptors(InterceptorRegistry registry) {
			registry.addInterceptor(new HandlerInterceptor() {
                @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception ex) {
                    DispatchControl.audit(request,response,db);
                }
				@Override
				public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
					response.setHeader("X-Content-Type-Options", "nosniff");
					response.setHeader("X-Frame-Options", "DENY");
					response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
					if (request.getRequestURI().startsWith("/api/")) {
						response.setHeader("Cache-Control", "no-store");
						// Let Spring's CORS handler answer browser preflight requests before
						// authentication is enforced for protected API resources.
						if ("OPTIONS".equals(request.getMethod()))
							return true;
						// Custom headers cannot be sent by cross-origin forms; CORS is intentionally
						// disabled.
						if (!Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())
								&& !"1".equals(request.getHeader("X-Shuttle-Request")))
							throw error(403, "Request verification failed.");
						if (!Set.of("/api/auth/login", "/api/auth/register", "/api/auth/verify-email",
								"/api/auth/password-reset/request", "/api/auth/password-reset/complete", "/api/health", "/api/safety/track", "/api/safety/track/photo","/api/availability/native-fix")
								.contains(request.getRequestURI())) {
							User current = user(request);
                            String expected = request.getHeader("X-Shuttle-Account");
							if (expected != null && !expected.equals(Long.toString(current.id())))
								throw error(401, "Account changed. Please sign in again.");
							if (Set.of("DRIVER","DISPATCHER").contains(current.role()) && db.queryForObject(
									"SELECT COUNT(*) FROM users WHERE id=? AND role=? AND active=true",
									Integer.class, current.id(), current.role()) == 0) {
								HttpSession session = request.getSession(false);
								if (session != null) {
									session.removeAttribute("user:"+current.role());
									Object generic = session.getAttribute("user");
									if (generic instanceof User u && u.id() == current.id())
										session.removeAttribute("user");
								}
								throw error(401, "This account is inactive. Contact administration.");
							}
                            DispatchControl.check(request,db,current);
						}
					}
					return true;
				}
			});
		}

		@Bean
		CommandLineRunner seed(JdbcTemplate db, @Value("${shuttle.seed-demo}") boolean enabled,
				@Value("${shuttle.demo-password}") String password) {
			return args -> {
				if (!enabled)
					return;
				if (password.length() < 10)
					throw new IllegalStateException("DEMO_PASSWORD must have at least 10 characters.");
				var encoder = new BCryptPasswordEncoder();
				String[][] users = { { "Alex Morgan", "passenger@shuttle.local", "PASSENGER", "" },
						{ "Jordan Lee", "dispatch@shuttle.local", "DISPATCHER", "" },
						{ "Sam Rivera", "driver@shuttle.local", "DRIVER", "SH-101 | Mercedes Sprinter" },
						{ "Taylor Brooks", "driver2@shuttle.local", "DRIVER", "SH-102 | Ford Transit" } };
				for (var u : users)
					if (db.queryForObject("SELECT COUNT(*) FROM users WHERE email=? AND role=?", Integer.class, u[1], u[2]) == 0)
						db.update("INSERT INTO users(name,email,password_hash,role,vehicle,dispatch_access) VALUES(?,?,?,?,?,?)", u[0],
								u[1], encoder.encode(password), u[2], u[3], u[2].equals("DISPATCHER")?"ADMINISTRATOR":"DISPATCHER");
				seedDemoVehicle(db, "driver@shuttle.local", 2022, "Mercedes-Benz", "Sprinter", "White", "SH-101");
				seedDemoVehicle(db, "driver2@shuttle.local", 2021, "Ford", "Transit", "Silver", "SH-102");
			};
		}

		private static void seedDemoVehicle(JdbcTemplate db, String email, int year, String make, String model,
				String color, String plate) {
			Long driverId = db.queryForObject("SELECT id FROM users WHERE email=? AND role='DRIVER'", Long.class, email);
			Integer assigned = db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND vehicle_id IS NOT NULL", Integer.class, driverId);
			if (assigned != null && assigned > 0) return;
			Long vehicleId = db.query("SELECT id FROM vehicles WHERE license_plate=? AND active=true", rs -> rs.next() ? rs.getLong(1) : null, plate);
			if (vehicleId == null) {
				db.update("INSERT INTO vehicles(vehicle_year,make,model,color,doors,seatbelts,wheelchair_ramp,license_plate) VALUES(?,?,?,?,?,8,false,?)",
						year, make, model, color, "4 doors", plate);
				vehicleId = db.queryForObject("SELECT id FROM vehicles WHERE license_plate=? AND active=true", Long.class, plate);
			}
			db.update("UPDATE users u JOIN vehicles v ON v.id=? SET u.vehicle_id=v.id,u.vehicle=v.display_label WHERE u.id=?",
					vehicleId, driverId);
		}
	}
}
