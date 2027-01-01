package com.trendvane.alert;

import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.Paged;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {

    record CreateAlert(@NotBlank String symbol, @NotBlank String direction, BigDecimal price, String note) {
    }

    private final AlertService alerts;

    AlertController(AlertService alerts) {
        this.alerts = alerts;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AlertService.AlertDto create(@Valid @RequestBody CreateAlert req) {
        return alerts.create(CurrentUser.id(), req.symbol(), req.direction(), req.price(), req.note());
    }

    /** status=ACTIVE (default) or HISTORY (triggered and cancelled). */
    @GetMapping
    Paged<AlertService.AlertDto> list(@RequestParam(defaultValue = "ACTIVE") String status, @RequestParam(defaultValue = "0") int page) {
        return alerts.list(CurrentUser.id(), status, page);
    }

    @PostMapping("/{id}/cancel")
    AlertService.AlertDto cancel(@PathVariable UUID id) {
        return alerts.cancel(CurrentUser.id(), id);
    }
}
