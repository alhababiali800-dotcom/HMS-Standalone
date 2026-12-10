# Hospital Management System

A Java 21 Swing desktop application for APU Medical Centre. It builds on the existing user and appointment domain model and adds role-based clinical and administrative workflows, all backed by UTF-8 `.txt` files.

This standalone version is based on the [shared HMS project](https://github.com/Vlexre/HMS/tree/09e40c3af91d0cea5176aa34e7a8b60d21bd81de).

## Run the standalone project

Use JDK 21 or newer. The project includes the Java sources, integration tests, and editor settings. Open this folder directly in NetBeans and choose **Run Project**. In VS Code, install the recommended **Extension Pack for Java** and choose **Run HMS** in the Run and Debug panel.

On Windows, run these commands from the project folder. The first opens the app and the second runs both integration tests.

```bat
run.bat
run.bat test
```

On macOS or Linux, use the following commands.

```sh
mkdir -p out
javac --release 21 -encoding UTF-8 -d out $(find src -name '*.java' -print)
java -cp out ui.Main
```

To run the integration check in the terminal:

```sh
mkdir -p out-test
javac --release 21 -encoding UTF-8 -d out-test $(find src -name '*.java' -print) test/IntegrationTest.java test/FeatureIntegrationTest.java
java -ea -cp out-test IntegrationTest && java -ea -cp out-test FeatureIntegrationTest
```

On first launch, create the initial administrator account in the setup dialog. The application creates data files as records are saved. You can choose another data directory with `java -cp out ui.Main ./sample-data`.

## Features

- Sign-in with PBKDF2 password hashes, first-run administrator setup, administrator-created staff accounts, and patient self-registration.
- Role-aware profiles and screens for administrative staff, medical managers, doctors, and patients.
- User management, doctor-to-manager assignments, department/specialty management, wards/clinics/rooms/lab/imaging assets, and doctor shift rosters.
- Patient appointment browsing in rostered 30-minute slots, booking, rescheduling, cancellation, and conflict checks.
- Configurable assessment types with numeric ranges, automatic medical grades and charges, consultation rates, accepted insurance networks, and invoices with calculated discounts.
- Clinical assessments and notes, prescriptions, lab/imaging requests, patient medical history, and feedback tied to a completed appointment.
- Reports for user, appointment, department, assessment, prescription, pending request, net revenue, and feedback metrics.
- Validation for required fields, email addresses, phone numbers, IDs, roles, dates, times, ranges, appointments, and references. User deletion is blocked while related records exist.
- Atomic text-file writes and startup loading. Records are readable tab-separated values; tabs, newlines, and backslashes inside a field are escaped.

Data is stored in `data/` files, including `users.txt`, `accounts.txt`, `appointments.txt`, `departments.txt`, `doctor_assignments.txt`, `assets.txt`, `shifts.txt`, `assessment_types.txt`, `assessments.txt`, `prescriptions.txt`, `service_requests.txt`, `feedback.txt`, `insurance_networks.txt`, `consultation_rates.txt`, and `invoices.txt`.

Each integration test creates and removes its own temporary data directory. The standalone project starts with an empty data directory and keeps runtime records outside version control.
