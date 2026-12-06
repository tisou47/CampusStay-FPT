package vn.fpt.campusstay.event;

/**
 * Staff planned (or moved) the time they come to a Room for a Maintenance Request: each student living in the Room,
 * and the student who reported it, is told when, so they can be there (user decision 02/12/2026).
 *
 * @param room   the Room's code, e.g. A-510
 * @param window the visit, "dd/MM/yyyy HH:mm – HH:mm" (campus time)
 */
public record MaintenanceVisitPlanned(long requestId, String code, long studentId, String title, String room,
        String window) {
}
