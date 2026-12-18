package com.trendvane.identity;

import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
class MeController {

    private final UserRepository users;

    MeController(UserRepository users) {
        this.users = users;
    }

    record Me(UUID id, String email, String displayName, String timezone, String role) {
        static Me of(User u) {
            return new Me(u.getId(), u.getEmail(), u.getDisplayName(), u.getTimezone(), u.getRole().name());
        }
    }

    record UpdateMe(@Size(min = 1, max = 60) String displayName, @Size(max = 64) String timezone) {
    }

    @GetMapping
    Me me() {
        return Me.of(users.findById(CurrentUser.id()).orElseThrow(() -> ApiException.notFound("User")));
    }

    @PatchMapping
    @Transactional
    Me update(@Valid @RequestBody UpdateMe req) {
        if (req.timezone() != null) {
            try {
                ZoneId.of(req.timezone());
            } catch (DateTimeException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Unknown timezone");
            }
        }
        User user = users.findById(CurrentUser.id()).orElseThrow(() -> ApiException.notFound("User"));
        user.updateProfile(req.displayName() == null ? null : req.displayName().trim(), req.timezone());
        return Me.of(user);
    }
}
