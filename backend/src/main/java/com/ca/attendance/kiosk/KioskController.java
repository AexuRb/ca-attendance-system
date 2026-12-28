package com.ca.attendance.kiosk;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("web")
@RequestMapping("/api/kiosk")
public class KioskController {
    private final DeviceProofs proofs;
    private final DeviceRegistry registry;
    private final KioskService service;

    public KioskController(DeviceProofs proofs, DeviceRegistry registry, KioskService service) {
        this.proofs = proofs;
        this.registry = registry;
        this.service = service;
    }

    @PostMapping("/pair")
    public DeviceProofs.PairTicket pair(@RequestBody Pair request) {
        return proofs.request(request.publicKey, request.description);
    }

    @PostMapping("/challenge")
    public DeviceProofs.Challenge challenge(@RequestBody ChallengeRequest request) {
        return proofs.challenge(registry.active(request.deviceId));
    }

    @PostMapping("/execute")
    public Object execute(@RequestBody DeviceProofs.Signed request) { return service.execute(request); }

    public record Pair(String publicKey, String description) {}
    public record ChallengeRequest(String deviceId) {}
}
