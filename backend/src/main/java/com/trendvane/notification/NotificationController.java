package com.trendvane.notification;

import com.trendvane.shared.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
class NotificationController {

    record EmailSetting(@NotNull Boolean emailEnabled) {
    }

    record PushKeys(@NotBlank @Size(max = 200) String p256dh, @NotBlank @Size(max = 100) String auth) {
    }

    /** The browser's PushSubscription.toJSON(), less expirationTime. */
    record PushSubscription(@NotBlank @Size(max = 2048) String endpoint, @NotNull @Valid PushKeys keys) {
    }

    record PushEndpoint(@NotBlank @Size(max = 2048) String endpoint) {
    }

    private final NotificationService notifications;
    private final NotificationSettingsService settings;

    NotificationController(NotificationService notifications, NotificationSettingsService settings) {
        this.notifications = notifications;
        this.settings = settings;
    }

    @GetMapping
    NotificationService.Inbox inbox(@RequestParam(defaultValue = "0") int page) {
        return notifications.inbox(CurrentUser.id(), page);
    }

    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@PathVariable UUID id) {
        notifications.markRead(CurrentUser.id(), id);
    }

    @PostMapping("/read-all")
    Map<String, Integer> readAll() {
        return Map.of("marked", notifications.markAllRead(CurrentUser.id()));
    }

    @GetMapping("/settings")
    NotificationSettingsService.NotificationSettings settings() {
        return settings.get(CurrentUser.id());
    }

    @PutMapping("/settings")
    NotificationSettingsService.NotificationSettings saveSettings(@Valid @RequestBody EmailSetting req) {
        return settings.setEmail(CurrentUser.id(), req.emailEnabled());
    }

    @PostMapping("/push-subscriptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void subscribe(@Valid @RequestBody PushSubscription req) {
        settings.subscribe(CurrentUser.id(), req.endpoint(), req.keys().p256dh(), req.keys().auth());
    }

    /** POST with a body: the endpoint is a long URL that should stay out of access logs. */
    @PostMapping("/push-subscriptions/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unsubscribe(@Valid @RequestBody PushEndpoint req) {
        settings.unsubscribe(CurrentUser.id(), req.endpoint());
    }

    /** Sends a test notification through every channel the user has on (at most 5 an hour). */
    @PostMapping("/test")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> test() {
        return Map.of("id", settings.sendTest(CurrentUser.id()));
    }
}
