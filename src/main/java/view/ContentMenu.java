package view;

import controller.ContentController;
import controller.ProgramControlException;
import model.AccessControl;
import model.AgentStatus;
import model.AssignmentRecord;
import model.MissionRules;
import model.MissionStatus;
import model.AuthenticationService;
import model.ContentEntry;
import model.ContentHit;
import model.ContentService;
import model.ContentType;
import model.CredentialException;
import model.MessageService;
import model.Role;
import model.Session;
import model.SessionAdmin;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Scanner;
import java.util.StringJoiner;

public class ContentMenu {
    private final ContentService content;
    private final ContentController navigation;
    private final AccessControl access = new AccessControl();
    private final AuthenticationService authentication;
    private final MessageMenu messages;
    private final SessionMenu sessionMenu;

    public ContentMenu(ContentService content) {
        this(content, null);
    }
    public ContentMenu(ContentService content, AuthenticationService authentication) {
        this(content, authentication, null);
    }

    /** Messaging is optional: with no service, the message options are not offered. */
    public ContentMenu(ContentService content, AuthenticationService authentication,
                       MessageService messageService) {
        this(content, authentication, messageService, null);
    }

    /** Session administration is optional too: with no SessionAdmin, option 14 is not offered. */
    public ContentMenu(ContentService content, AuthenticationService authentication,
                       MessageService messageService, SessionAdmin sessionAdmin) {
        this.content = content;
        this.navigation = new ContentController(content, authentication);
        this.authentication = authentication;
        this.messages = messageService == null ? null : new MessageMenu(messageService);
        this.sessionMenu = sessionAdmin == null ? null : new SessionMenu(sessionAdmin);
    }

    public void run(Scanner in, PrintStream out, Session session) {
        if (!access.canReadContent(session)) {
            out.println("Please log in first.");
            return;
        }
        while (true) {
            out.println("\n1) Briefs\n2) Agents\n3) Facilities\n4) Exit");
            if (access.canViewAuditLog(session)) {
                out.println("5) Review audit log");
            }
            if (authentication != null && access.canCreateUsers(session)) {
                out.println("6) Create user\n7) Promote user\n8) Demote user");
            }
            if (messages != null && access.canSendMessage(session)) {
                messages.showNotice(out, session);
                out.println("9) Send a message\n10) My messages");
            }
            out.println("11) Missions\n12) Countries");
            if (access.canSearch(session)) {
                out.println("13) Search all records");
            }
            if (sessionMenu != null && access.canManageSessions(session)) {
                out.println("14) Manage web sessions");
            }
            String choice = prompt(in, out, "Choose: ");
            if (choice == null || choice.equals("4")) {
                out.println("Goodbye.");
                return;
            }
            try {
                switch (choice) {
                    case "1": browse(ContentType.BRIEF, in, out, session); break;
                    case "2": browse(ContentType.AGENT, in, out, session); break;
                    case "3": browse(ContentType.FACILITY, in, out, session); break;
                    case "9":
                        if (messages != null && access.canSendMessage(session)) {
                            messages.send(in, out, session);
                        } else {
                            out.println("Please choose a displayed option.");
                        }
                        break;
                    case "10":
                        if (messages != null && access.canReadMessages(session)) {
                            messages.showInbox(out, session);
                        } else {
                            out.println("Please choose a displayed option.");
                        }
                        break;
                    case "11": browse(ContentType.MISSION, in, out, session); break;
                    case "12": browse(ContentType.COUNTRY, in, out, session); break;
                    case "13": search(in, out, session); break;
                    case "14":
                        if (sessionMenu != null && access.canManageSessions(session)) {
                            sessionMenu.run(in, out, session);
                        } else {
                            out.println("Access denied.");
                        }
                        break;
                    case "6": case "7": case "8":
                        manageUser(choice, in, out, session);
                        break;
                    case "5":
                        if (!access.canViewAuditLog(session)) {
                            out.println("Access denied.");
                            break;
                        }
                        out.println(ContentText.audit(navigation.audit(session)));
                        break;
                    default: out.println("Please choose a displayed option.");
                }
            } catch (ProgramControlException exception) {
                out.println("Error: " + exception.getMessage());
            }
        }
    }

    private void manageUser(String choice, Scanner in, PrintStream out, Session session) {
        if (authentication == null || !access.canCreateUsers(session)) {
            out.println("Access denied.");
            return;
        }
        try {
            if (!choice.equals("6")) {
                out.println("Users: " + String.join(", ", authentication.listUsernames()));
            }
            String username = prompt(in, out, "Username: ");
            if (username == null) {
                return;
            }
            switch (choice) {
                case "6": authentication.createUser(username); break;
                case "7": authentication.promote(session.getUsername(), username); break;
                case "8": authentication.demote(session.getUsername(), username); break;
                default: throw new IllegalArgumentException("Unknown user action");
            }
            out.println(choice.equals("6") ? "User created. They choose their password at first login." : "Role updated.");
        } catch (CredentialException exception) {
            out.println("Error: " + exception.getMessage());
        }
    }

    private void browse(ContentType type, Scanner in, PrintStream out, Session session) throws ProgramControlException {
        while (true) {
            out.println("\n" + type.table + "\n1) List entries\n2) Read entry");
            if (access.canCreateContent(session)) {
                out.println("3) Add entry");
            }
            out.println("4) Back");
            if (access.canCreateContent(session)) {
                out.println("5) Update entry");
                if (type == ContentType.MISSION) {
                    out.println("6) Set mission facility\n7) Assign agent to mission\n8) Attach brief to mission");
                    out.println("9) Set mission rules\n10) Set mission status");
                }
                if (type == ContentType.FACILITY) {
                    out.println("6) Set facility country");
                }
                if (type == ContentType.AGENT) {
                    out.println("6) Set agent status");
                }
            }
            String choice = prompt(in, out, "Choose: ");
            if (choice == null || choice.equals("4")) {
                return;
            }
            try {
                switch (choice) {
                    case "1": showList(type, out, session); break;
                    case "2":
                        String value = prompt(in, out, "Entry ID: ");
                        if (value == null) {
                            return;
                        }
                        ContentEntry entry = navigation.read(type, Integer.parseInt(value), session);
                        out.print(ContentText.record(type, entry));
                        if (type == ContentType.MISSION) {
                            showMissionRelationships(entry.id(), out, session);
                        }
                        if (type == ContentType.FACILITY) {
                            showFacilityCountry(entry.id(), out, session);
                        }
                        if (type == ContentType.MISSION) {
                            out.println("Rules: " + content.rulesFor(entry.id(), session).label);
                            out.println("Status: "
                                    + content.missionStatusFor(entry.id(), session).label);
                        }
                        if (type == ContentType.AGENT) {
                            out.println("Status: "
                                    + content.agentStatusFor(entry.id(), session).label);
                        }
                        showRelated(type, entry.id(), out, session);
                        break;
                    case "3":
                        if (!access.canCreateContent(session)) {
                            out.println("Access denied.");
                            break;
                        }
                        if (type == ContentType.MISSION) {
                            createMission(in, out, session);
                            break;
                        }
                        List<String> values = promptValues(type, in, out, session);
                        if (values == null) {
                            return;
                        }
                        content.add(type, values, session);
                        out.println("Entry added.");
                        showList(type, out, session);
                        break;
                    case "5":
                        if (!access.canCreateContent(session)) {
                            out.println("Access denied.");
                            break;
                        }
                        String id = prompt(in, out, "Entry ID: ");
                        if (id == null) {
                            return;
                        }
                        List<String> replacements = promptValues(type, in, out, session);
                        if (replacements == null) {
                            return;
                        }
                        content.update(type, Integer.parseInt(id), replacements, session);
                        out.println("Entry updated.");
                        showList(type, out, session);
                        break;
                    case "9":
                        if (type != ContentType.MISSION) {
                            out.println("Please choose a displayed option.");
                        } else if (!access.canCreateContent(session)) {
                            out.println("Access denied.");
                        } else {
                            setMissionRules(in, out, session);
                        }
                        break;
                    case "10":
                        if (type != ContentType.MISSION) {
                            out.println("Please choose a displayed option.");
                        } else if (!access.canCreateContent(session)) {
                            out.println("Access denied.");
                        } else {
                            setMissionStatus(in, out, session);
                        }
                        break;
                    case "6": case "7": case "8":
                        if (choice.equals("6") && type == ContentType.FACILITY) {
                            if (access.canCreateContent(session)) {
                                setFacilityCountry(in, out, session);
                            } else {
                                out.println("Access denied.");
                            }
                        } else if (choice.equals("6") && type == ContentType.AGENT) {
                            if (access.canCreateContent(session)) {
                                setAgentStatus(in, out, session);
                            } else {
                                out.println("Access denied.");
                            }
                        } else if (type != ContentType.MISSION) {
                            out.println("Please choose a displayed option.");
                        } else if (!access.canCreateContent(session)) {
                            out.println("Access denied.");
                        } else {
                            changeMissionRelationship(choice, in, out, session);
                        }
                        break;
                    default: out.println("Please choose a displayed option.");
                }
            } catch (NumberFormatException exception) {
                out.println("Enter a numeric entry ID.");
            } catch (ProgramControlException exception) {
                out.println("Error: " + exception.getMessage());
            }
        }
    }

    private void search(Scanner in, PrintStream out, Session session) throws ProgramControlException {
        String query = prompt(in, out, "Search for: ");
        if (query == null) {
            return;
        }
        List<ContentHit> hits = navigation.search(query, session);
        if (hits.isEmpty()) {
            out.println("No matches.");
            return;
        }
        for (ContentHit hit : hits) {
            out.println(hit.type().table + ": " + ContentText.title(hit.type(), hit.entry()));
        }
    }

    /** What a record is connected to, read from the model so a rename shows up here at once. */
    private void showRelated(ContentType type, int id, PrintStream out, Session session)
            throws ProgramControlException {
        switch (type) {
            case AGENT -> {
                out.println("Facility: " + describe(ContentType.FACILITY,
                        navigation.facilityOf(id, session).map(List::of).orElse(List.of())));
                out.println("Missions: " + describe(ContentType.MISSION,
                        navigation.missionsFor(id, session)));
                out.println("Mission history: " + history(navigation.missionHistoryFor(id, session)));
            }
            case FACILITY -> {
                out.println("Agents: " + describe(ContentType.AGENT, navigation.agentsAt(id, session)));
                out.println("Missions: " + describe(ContentType.MISSION,
                        navigation.missionsAt(id, session)));
            }
            case COUNTRY -> out.println("Facilities: " + describe(ContentType.FACILITY,
                    navigation.facilitiesIn(id, session)));
            case BRIEF -> out.println("Mission: " + describe(ContentType.MISSION,
                    navigation.missionOf(id, session).map(List::of).orElse(List.of())));
            default -> { }
        }
    }

    private static String history(List<AssignmentRecord> records) {
        if (records.isEmpty()) {
            return "None";
        }
        StringJoiner joined = new StringJoiner(", ");
        for (AssignmentRecord record : records) {
            joined.add(ContentText.history(record));
        }
        return joined.toString();
    }

    private static String describe(ContentType type, List<ContentEntry> entries) {
        if (entries.isEmpty()) {
            return "None";
        }
        StringJoiner joined = new StringJoiner(", ");
        for (ContentEntry entry : entries) {
            joined.add(ContentText.title(type, entry));
        }
        return joined.toString();
    }

    /**
     * A mission needs a facility and a first agent, so all three are collected
     * before anything is saved and handed to the model as one call.
     */
    private void createMission(Scanner in, PrintStream out, Session session)
            throws ProgramControlException {
        List<String> values = promptValues(ContentType.MISSION, in, out, session);
        if (values == null) {
            return;
        }
        out.println("Choose the facility that runs this mission:");
        showList(ContentType.FACILITY, out, session);
        String facilityText = prompt(in, out, "Facility ID: ");
        if (facilityText == null) {
            return;
        }
        out.println("Choose its first agent. Any facility is allowed.");
        showList(ContentType.AGENT, out, session);
        String agentText = prompt(in, out, "Agent ID: ");
        if (agentText == null) {
            return;
        }
        int missionId = content.addMission(values, Integer.parseInt(facilityText),
                Integer.parseInt(agentText), session);
        out.println("Mission " + missionId + " added.");
        showMissionRelationships(missionId, out, session);
    }

    /** Choose one value of an enumerated column by its number. */
    private String chooseValue(Scanner in, PrintStream out, String prompt, String[] names,
                               String[] labels) {
        out.println(prompt);
        for (int index = 0; index < names.length; index++) {
            out.println((index + 1) + ") " + labels[index]);
        }
        String answer = prompt(in, out, "Choose: ");
        if (answer == null) {
            return null;
        }
        try {
            int picked = Integer.parseInt(answer.trim());
            if (picked < 1 || picked > names.length) {
                out.println("Please choose a displayed option.");
                return null;
            }
            return names[picked - 1];
        } catch (NumberFormatException exception) {
            out.println("Please choose a displayed option.");
            return null;
        }
    }

    private void setMissionRules(Scanner in, PrintStream out, Session session)
            throws ProgramControlException {
        String id = prompt(in, out, "Mission ID: ");
        if (id == null) {
            return;
        }
        MissionRules[] all = MissionRules.values();
        String[] names = new String[all.length];
        String[] labels = new String[all.length];
        for (int index = 0; index < all.length; index++) {
            names[index] = all[index].name();
            labels[index] = all[index].label;
        }
        String chosen = chooseValue(in, out, "Choose the rules this mission runs under:",
                names, labels);
        if (chosen == null) {
            return;
        }
        content.setRules(Integer.parseInt(id), MissionRules.valueOf(chosen), session);
        out.println("Mission rules updated.");
    }

    private void setMissionStatus(Scanner in, PrintStream out, Session session)
            throws ProgramControlException {
        String id = prompt(in, out, "Mission ID: ");
        if (id == null) {
            return;
        }
        MissionStatus[] all = MissionStatus.values();
        String[] names = new String[all.length];
        String[] labels = new String[all.length];
        for (int index = 0; index < all.length; index++) {
            names[index] = all[index].name();
            labels[index] = all[index].label;
        }
        String chosen = chooseValue(in, out, "Choose the mission status:", names, labels);
        if (chosen == null) {
            return;
        }
        content.setMissionStatus(Integer.parseInt(id), MissionStatus.valueOf(chosen), session);
        out.println(MissionStatus.valueOf(chosen) == MissionStatus.INACTIVE
                ? "Mission status updated. An inactive mission has no current agents and takes "
                        + "on no new ones; ended assignments stay in each agent's mission history."
                : "Mission status updated. The mission can take on agents again.");
    }

    private void setAgentStatus(Scanner in, PrintStream out, Session session)
            throws ProgramControlException {
        String id = prompt(in, out, "Agent ID: ");
        if (id == null) {
            return;
        }
        AgentStatus[] all = AgentStatus.values();
        String[] names = new String[all.length];
        String[] labels = new String[all.length];
        for (int index = 0; index < all.length; index++) {
            names[index] = all[index].name();
            labels[index] = all[index].label;
        }
        String chosen = chooseValue(in, out, "Choose the agent status:", names, labels);
        if (chosen == null) {
            return;
        }
        content.setAgentStatus(Integer.parseInt(id), AgentStatus.valueOf(chosen), session);
        out.println("Agent status updated.");
    }

    /** A facility's country, read through the key so a rename shows here. */
    private void showFacilityCountry(int facilityId, PrintStream out, Session session)
            throws ProgramControlException {
        out.println("Country: " + content.countryFor(facilityId, session)
                .map(country -> ContentText.title(ContentType.COUNTRY, country))
                .orElse("Unassigned"));
    }

    private void setFacilityCountry(Scanner in, PrintStream out, Session session)
            throws ProgramControlException {
        String facility = prompt(in, out, "Facility ID: ");
        if (facility == null) {
            return;
        }
        out.println("Choose the country this facility is in:");
        showList(ContentType.COUNTRY, out, session);
        String country = prompt(in, out, "Country ID: ");
        if (country == null) {
            return;
        }
        content.setCountry(Integer.parseInt(facility), Integer.parseInt(country), session);
        out.println("Facility country updated.");
    }

    private void showMissionRelationships(int missionId, PrintStream out, Session session)
            throws ProgramControlException {
        Optional<ContentEntry> facility = content.facilityFor(missionId, session);
        out.println("Facility: " + facility.map(entry -> ContentText.title(ContentType.FACILITY, entry))
                .orElse("None"));
        out.println("Agents: " + titles(ContentType.AGENT, content.agentsFor(missionId, session)));
        out.println("Briefs: " + titles(ContentType.BRIEF, content.briefsFor(missionId, session)));
    }

    private String titles(ContentType type, List<ContentEntry> entries) {
        StringJoiner titles = new StringJoiner(", ");
        for (ContentEntry entry : entries) {
            titles.add(ContentText.title(type, entry));
        }
        return titles.length() == 0 ? "None" : titles.toString();
    }

    private void changeMissionRelationship(String choice, Scanner in, PrintStream out,
                                           Session session) throws ProgramControlException {
        String missionText = prompt(in, out, "Mission ID: ");
        if (missionText == null) {
            return;
        }
        int missionId = Integer.parseInt(missionText);
        ContentType targetType = switch (choice) {
            case "6" -> ContentType.FACILITY;
            case "7" -> ContentType.AGENT;
            default -> ContentType.BRIEF;
        };
        showList(targetType, out, session);
        String targetText = prompt(in, out, targetType.name().charAt(0)
                + targetType.name().substring(1).toLowerCase() + " ID: ");
        if (targetText == null) {
            return;
        }
        int targetId = Integer.parseInt(targetText);
        switch (choice) {
            case "6":
                content.setFacility(missionId, targetId, session);
                out.println("Facility saved.");
                break;
            case "7":
                content.assignAgent(missionId, targetId, session);
                out.println("Agent assigned.");
                break;
            default:
                content.attachBrief(missionId, targetId, session);
                out.println("Brief attached.");
        }
    }

    private List<String> promptValues(ContentType type, Scanner in, PrintStream out,
                                      Session session) throws ProgramControlException {
        if (type == ContentType.AGENT) {
            out.println("Choose an existing facility ID:");
            showList(ContentType.FACILITY, out, session);
        }
        List<String> values = new ArrayList<>();
        for (String field : type.fields) {
            String input = prompt(in, out, field
                    + (field.contains("date") ? " (YYYY-MM-DD; death may be blank)" : "")
                    + ": ");
            if (input == null) {
                out.println("Entry cancelled.");
                return null;
            }
            values.add(input);
        }
        return values;
    }

    private void showList(ContentType type, PrintStream out, Session session) throws ProgramControlException {
        List<ContentEntry> entries = navigation.list(type, session);
        if (entries.isEmpty()) {
            out.println("No entries available.");
        }
        for (ContentEntry entry : entries) {
            out.println(ContentText.title(type, entry));
        }
    }

    private String prompt(Scanner in, PrintStream out, String message) {
        out.print(message);
        return in.hasNextLine() ? in.nextLine().trim() : null;
    }
}