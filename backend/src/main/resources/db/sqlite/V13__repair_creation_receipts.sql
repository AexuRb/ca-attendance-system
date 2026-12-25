CREATE TABLE repair_creation_receipts (
  operator_student_no TEXT NOT NULL,
  request_id TEXT NOT NULL,
  request_hash TEXT NOT NULL,
  case_id INTEGER NOT NULL,
  case_no TEXT NOT NULL,
  PRIMARY KEY (operator_student_no, request_id)
);

CREATE INDEX idx_public_submissions_student_time
ON public_attendance_submissions (student_no, submitted_at);
