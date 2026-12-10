package utils;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import models.Appointment;
import models.User;
import utils.HospitalFeatureService.Module;

public interface HospitalDataRepository {
    ArrayList<User> loadUsers() throws IOException;
    ArrayList<Appointment> loadAppointments() throws IOException;
    List<String[]> loadAccounts() throws IOException;
    List<String[]> loadModule(Module module) throws IOException;
    void saveUsers(List<User> users) throws IOException;
    void saveAppointments(List<Appointment> appointments) throws IOException;
    void saveIdentity(List<User> users, List<String[]> accounts) throws IOException;
    void saveModule(Module module, List<String[]> rows) throws IOException;
    void appendAudit(String time, String actor, String action, String record) throws IOException;
    void backup(Path output) throws IOException;
}
