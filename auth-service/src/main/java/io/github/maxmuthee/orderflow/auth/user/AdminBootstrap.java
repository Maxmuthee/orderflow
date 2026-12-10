package io.github.maxmuthee.orderflow.auth.user;

import io.github.maxmuthee.orderflow.auth.config.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Creates the first admin from ADMIN_EMAIL / ADMIN_PASSWORD so there is someone to promote others. */
@Component
class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AuthProperties props;
    private final UserRepository users;
    private final PasswordEncoder encoder;

    AdminBootstrap(AuthProperties props, UserRepository users, PasswordEncoder encoder) {
        this.props = props;
        this.users = users;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        var admin = props.admin();
        if (admin == null || admin.email() == null || admin.email().isBlank()
                || admin.password() == null || admin.password().isBlank()) {
            return;
        }
        String email = admin.email().trim().toLowerCase();
        if (users.existsByEmail(email)) {
            return;
        }
        users.save(new User(email, encoder.encode(admin.password()), "Administrator", Role.ADMIN));
        log.info("created bootstrap admin {}", email);
    }
}
