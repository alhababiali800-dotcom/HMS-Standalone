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

- Sign-in with PBKDF2 password hashes, first-run administrator setup, staff account management, password resets, and patient self-registration.
- Role-aware profiles and screens for administrative staff, medical managers, doctors, and patients.
- User management, doctor-to-manager assignments, department/specialty management, wards/clinics/rooms/lab/imaging assets, and doctor shift rosters.
- Patient appointment browsing in rostered 30-minute slots, booking, rescheduling, cancellation, conflict checks, and visit completion by the assigned doctor or an administrator.
- Configurable assessment types with numeric ranges, automatic medical grades and charges, consultation rates, accepted insurance networks, and invoices with calculated discounts.
- Clinical assessments, prescriptions, lab/imaging requests, and one patient rating per completed visit.
- Reports for user, appointment, department, assessment, prescription, pending request, net revenue, and feedback metrics.
- Validation for required fields, email addresses, phone numbers, IDs, roles, dates, times, ranges, appointments, and references. User deletion is blocked while related records exist.
- Searchable tables, an activity log, and local ZIP backups for administrators.
- Arabic and English throughout the workspace, with right-to-left navigation, forms and tables in Arabic. The language control is available on the sign-in screen and in the workspace header.
- Role-specific overview pages, a schedule preview, and direct shortcuts for common actions.

## Data and backups

HMS opens a single session for each data folder and rejects a save if another process changed the underlying records. Select **Export backup** as an administrator to save a copy of the active records. To verify or restore a backup, extract it into a separate folder and pass that folder to `ui.Main` as its first argument.

HMS reads the standalone project's existing `users.txt` and `accounts.txt`. The next account change writes both together in `identity.txt`, which becomes the active source for user and account records. Existing clinical records without appointment IDs remain readable. New assessments, prescriptions, requests, and ratings refer to completed visits.

The data files and ZIP backups are readable local files. Store them on a protected device or encrypted volume and restrict folder access to authorized staff. Invoice reporting separates amounts invoiced from invoices marked paid. The latter reflects invoice status and does not record individual payment transactions.

Each integration test creates and removes its own temporary data directory. The standalone project starts with an empty data directory and keeps runtime records outside version control.
