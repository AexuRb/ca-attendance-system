package com.ca.attendance.kiosk;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("web")
@RequestMapping("/api/devices")
public class DeviceController {
    private final DeviceRegistry registry;
    public DeviceController(DeviceRegistry registry) { this.registry = registry; }

    @GetMapping
    public DeviceRegistry.Inventory list() { return registry.list(); }

    @PostMapping("/preview")
    public DeviceProofs.PairTicket preview(@RequestBody Review review) { return registry.preview(review.code); }

    @PostMapping
    public DeviceRegistry.Device approve(@RequestBody DeviceRegistry.Approval approval) { return registry.approve(approval); }

    @PutMapping("/limit")
    public DeviceRegistry.Inventory limit(@RequestBody Limit limit) { return registry.setLimit(limit.limit); }

    @PutMapping("/{id}")
    public DeviceRegistry.Device edit(@PathVariable String id, @RequestBody DeviceRegistry.Grant grant) {
        return registry.edit(id, grant);
    }

    @PutMapping("/{id}/task")
    public DeviceRegistry.Device task(@PathVariable String id, @RequestBody DeviceRegistry.Task task) {
        return registry.task(id, task);
    }

    public record Review(String code) {}
    public record Limit(int limit) {}
}
