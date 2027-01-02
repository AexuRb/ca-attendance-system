package com.ca.attendance.training;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@Profile("web")
@RestController
@RequestMapping("/api/trainings/{id}")
public class WebTrainingController {
    private final WebTrainingRules rules;
    private final TrainingService trainings;
    public WebTrainingController(WebTrainingRules rules, TrainingService trainings) {
        this.rules = rules;
        this.trainings = trainings;
    }

    @DeleteMapping("/permanent")
    public void remove(@PathVariable long id, @RequestParam long rosterRevision) {
        trainings.deleteWebSession(id, rosterRevision);
    }

    @GetMapping("/duration")
    public WebTrainingRules.Preview preview(@PathVariable long id) { return rules.preview(id); }

    @PutMapping("/duration")
    public WebTrainingRules.Preview change(@PathVariable long id, @RequestBody WebTrainingRules.Change change) {
        return rules.change(id, change);
    }
}
