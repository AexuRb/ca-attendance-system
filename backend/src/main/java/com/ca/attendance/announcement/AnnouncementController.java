package com.ca.attendance.announcement;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Profile("web")
@RestController
public class AnnouncementController {
    private final AnnouncementService announcements;

    public AnnouncementController(AnnouncementService announcements) { this.announcements = announcements; }

    @GetMapping("/api/public/announcements")
    public List<AnnouncementService.Notice> anonymous(@RequestParam(defaultValue = "1") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        return announcements.visible(true, page, size);
    }

    @GetMapping("/api/announcements")
    public List<AnnouncementService.Notice> visible(@RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return announcements.visible(false, page, size);
    }

    @GetMapping("/api/announcements/manage")
    public List<AnnouncementService.Managed> manage(@RequestParam(defaultValue = "1") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return announcements.list(page, size);
    }

    @PostMapping("/api/announcements")
    public AnnouncementService.Managed create(@RequestBody AnnouncementService.Edit edit) {
        return announcements.save(null, edit);
    }

    @PutMapping("/api/announcements/{id}")
    public AnnouncementService.Managed edit(@PathVariable long id, @RequestBody AnnouncementService.Edit edit) {
        return announcements.save(id, edit);
    }

    @PostMapping("/api/announcements/{id}/withdraw")
    public AnnouncementService.Managed withdraw(@PathVariable long id, @RequestParam long revision) {
        return announcements.withdraw(id, revision);
    }

    @DeleteMapping("/api/announcements/{id}")
    public void delete(@PathVariable long id, @RequestParam long revision) {
        announcements.delete(id, revision);
    }
}
