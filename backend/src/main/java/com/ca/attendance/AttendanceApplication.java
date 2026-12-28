package com.ca.attendance;

import com.ca.attendance.maintenance.OfflineRestore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AttendanceApplication {
    public static void main(String[] args) {
        if (args.length > 0 && ("restore-new".equals(args[0]) || "restore-new-web".equals(args[0]))) {
            OfflineRestore.run(args);
            return;
        }
        SpringApplication.run(AttendanceApplication.class, args);
    }
}
