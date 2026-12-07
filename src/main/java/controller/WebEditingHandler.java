package controller;

import com.sun.net.httpserver.HttpExchange;
import model.ContentEntry;
import model.ContentNotFoundException;
import model.AgentStatus;
import model.ContentType;
import model.MissionRules;
import model.MissionStatus;
import model.Session;
import view.ContentText;
import view.HtmlView;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static controller.HttpWebServer.*;

final class WebEditingHandler {
    private final ContentController content;
    private final WebFormData forms = new WebFormData();
    private final String secret = UUID.randomUUID().toString();

    WebEditingHandler(ContentController content) {
        this.content = content;
    }

    void handle(HttpExchange exchange, String path, Session session, String sessionToken,
                HtmlView view) throws IOException, ProgramControlException {
        if (!session.isAdmin()) {
            send(exchange, 403, view.error("Administrator access required."));
            return;
        }
        String csrf = csrf(sessionToken);
        boolean submitting = path.equals("/create") || path.equals("/update");
        Map<String, String> input = submitting ? forms.read(exchange)
                : WebFormData.parameters(exchange.getRequestURI().getRawQuery());
        if (input == null) {
            send(exchange, 413, view.error("Form is too large."));
            return;
        }
        if (submitting && !MessageDigest.isEqual(csrf.getBytes(StandardCharsets.UTF_8),
                input.getOrDefault("csrf", "").getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("Invalid CSRF token");
        }
        ContentType type = contentType(input.get("type"));
        boolean creating = path.equals("/new") || path.equals("/create");
        Set<String> expected = new HashSet<>(Set.of("type"));
        if (!creating) {
            expected.add("id");
        }
        if (submitting) {
            expected.add("csrf");
            expected.addAll(type.fields);
            if (creating && type == ContentType.MISSION) {
                expected.addAll(Set.of("facility_id", "agent_id"));
            }
        }
        // A facility's country is optional in the request although the form
        // always offers it, because the column is nullable: a facility may
        // exist before its country is known. Anything outside these two sets
        // is still refused.
        Set<String> optional = new HashSet<>();
        if (submitting && type == ContentType.FACILITY) {
            optional.add("country_id");
        }
        // Rules and statuses are offered when editing an existing record. They
        // are optional in the request because the column always holds a value;
        // an absent field leaves the stored one alone, which also keeps older
        // forms and direct requests working.
        if (submitting && !creating && type == ContentType.MISSION) {
            optional.addAll(Set.of("rules", "status"));
        }
        if (submitting && !creating && type == ContentType.AGENT) {
            optional.add("status");
        }
        Set<String> allowed = new HashSet<>(expected);
        allowed.addAll(optional);
        if (creating && type == ContentType.BRIEF) {
            allowed.add("mission_id");
        }
        if (!input.keySet().containsAll(expected) || !allowed.containsAll(input.keySet())) {
            throw new IllegalArgumentException("Unexpected or missing fields");
        }
        Integer id = creating ? null : positiveId(input.get("id"));
        if (!submitting) {
            Map<String, String> selection = selected(type, creating, id, session);
            if (input.containsKey("mission_id") && !input.get("mission_id").isBlank()) {
                int missionId = positiveId(input.get("mission_id"));
                content.read(ContentType.MISSION, missionId, session);
                selection = Map.of("mission_id", Integer.toString(missionId));
            }
            WebEditForm form = creating ? content.newForm(type, session) : content.editForm(type, id, session);
            send(exchange, 200, view.editForm(form, csrf, choices(type, creating, session),
                    selection, null));
            return;
        }
        List<String> values = type.fields.stream().map(input::get).toList();
        WebEditForm submitted = new WebEditForm(type, id, values);
        Integer missionId = null;
        try {
            Integer facilityId = null;
            Integer agentId = null;
            Integer countryId = null;
            if (type == ContentType.AGENT || (creating && type == ContentType.MISSION)) {
                facilityId = relationship(ContentType.FACILITY, input.get("facility_id"), session);
            }
            if (creating && type == ContentType.MISSION) {
                agentId = relationship(ContentType.AGENT, input.get("agent_id"), session);
            }
            String chosenCountry = input.get("country_id");
            if (type == ContentType.FACILITY && chosenCountry != null && !chosenCountry.isBlank()) {
                countryId = relationship(ContentType.COUNTRY, chosenCountry, session);
            }
            String chosenMission = input.get("mission_id");
            if (creating && type == ContentType.BRIEF && chosenMission != null && !chosenMission.isBlank()) {
                missionId = relationship(ContentType.MISSION, chosenMission, session);
                content.createBrief(values, missionId, session);
            } else if (creating) {
                content.create(type, values, type == ContentType.MISSION ? facilityId : null,
                        agentId, countryId, session);
            } else {
                content.editForm(type, id, session);
                if (type == ContentType.MISSION || type == ContentType.AGENT) {
                    updateWithSelectors(type, id, values, input, session);
                } else {
                    content.update(type, id, values, countryId, session);
                }
            }
        } catch (WebValidationException exception) {
            send(exchange, 400, view.editForm(submitted, csrf, choices(type, creating, session), input,
                    exception.getMessage()));
            return;
        }
        redirect(exchange, missionId != null ? "/record?type=missions&id=" + missionId
                : creating ? "/content?type=" + type.table
                : "/record?type=" + type.table + "&id=" + id);
    }

    private void updateWithSelectors(ContentType type, int id, List<String> values,
                                     Map<String, String> input, Session session) throws ProgramControlException {
        try {
            MissionRules chosenRules = null;
            MissionStatus chosenMissionStatus = null;
            AgentStatus chosenAgentStatus = null;
            if (type == ContentType.MISSION) {
                String rules = input.get("rules");
                if (rules != null && !rules.isBlank()) {
                    chosenRules = MissionRules.parse(rules).orElseThrow(
                            () -> new WebValidationException("Choose a value for rules."));
                }
                String status = input.get("status");
                if (status != null && !status.isBlank()) {
                    chosenMissionStatus = MissionStatus.parse(status).orElseThrow(
                            () -> new WebValidationException("Choose a value for status."));
                }
            }
            if (type == ContentType.AGENT) {
                String status = input.get("status");
                if (status != null && !status.isBlank()) {
                    chosenAgentStatus = AgentStatus.parse(status).orElseThrow(
                            () -> new WebValidationException("Choose a value for status."));
                }
            }
            content.updateWithSelectors(type, id, values, chosenRules, chosenMissionStatus, chosenAgentStatus, session);
        } catch (WebValidationException exception) {
            throw exception;
        } catch (ProgramControlException exception) {
            if (exception.getCause() != null) {
                throw exception;
            }
            throw new WebValidationException(exception.getMessage());
        }
    }

    /** One option per constant: the stored name as the value, the label as the text. */
    private static List<HtmlView.Link> enumOptions(Object[] constants) {
        List<HtmlView.Link> options = new ArrayList<>();
        for (Object constant : constants) {
            if (constant instanceof MissionRules rules) {
                options.add(new HtmlView.Link(rules.label, rules.name()));
            } else if (constant instanceof MissionStatus status) {
                options.add(new HtmlView.Link(status.label, status.name()));
            } else if (constant instanceof AgentStatus status) {
                options.add(new HtmlView.Link(status.label, status.name()));
            }
        }
        return options;
    }

    private Map<String, List<HtmlView.Link>> choices(ContentType type, boolean creating, Session session)
            throws ProgramControlException {
        Map<String, List<HtmlView.Link>> choices = new LinkedHashMap<>();
        if (!creating && type == ContentType.MISSION) {
            choices.put("rules", enumOptions(MissionRules.values()));
            choices.put("status", enumOptions(MissionStatus.values()));
        }
        if (!creating && type == ContentType.AGENT) {
            choices.put("status", enumOptions(AgentStatus.values()));
        }
        if (creating && type == ContentType.BRIEF) {
            choices.put("mission_id", options(ContentType.MISSION, session));
        }
        if (type == ContentType.AGENT || (creating && type == ContentType.MISSION)) {
            choices.put("facility_id", options(ContentType.FACILITY, session));
        }
        if (creating && type == ContentType.MISSION) {
            choices.put("agent_id", options(ContentType.AGENT, session));
        }
        if (type == ContentType.FACILITY) {
            choices.put("country_id", options(ContentType.COUNTRY, session));
        }
        return choices;
    }

    /** The relationship values a form opens with, so an edit shows the current choice. */
    private Map<String, String> selected(ContentType type, boolean creating, Integer id,
                                         Session session) throws ProgramControlException {
        if (creating) {
            return Map.of();
        }
        Map<String, String> current = new LinkedHashMap<>();
        if (type == ContentType.FACILITY) {
            content.countryFor(id, session).ifPresent(country ->
                    current.put("country_id", Integer.toString(country.id())));
        }
        if (type == ContentType.MISSION) {
            current.put("rules", content.rulesFor(id, session).name());
            current.put("status", content.missionStatusFor(id, session).name());
        }
        if (type == ContentType.AGENT) {
            current.put("status", content.agentStatusFor(id, session).name());
        }
        return current;
    }

    private List<HtmlView.Link> options(ContentType type, Session session) throws ProgramControlException {
        List<HtmlView.Link> links = new ArrayList<>();
        for (ContentEntry entry : content.list(type, session)) {
            links.add(new HtmlView.Link(ContentText.title(type, entry), Integer.toString(entry.id())));
        }
        return links;
    }

    private int relationship(ContentType type, String value, Session session) throws ProgramControlException {
        try {
            int id = positiveId(value);
            content.read(type, id, session);
            return id;
        } catch (IllegalArgumentException | ContentNotFoundException exception) {
            throw new WebValidationException("Choose an existing " + type.table + " record.");
        }
    }

    private static int positiveId(String value) {
        int id = Integer.parseInt(value);
        if (id < 1) {
            throw new IllegalArgumentException("Invalid ID");
        }
        return id;
    }

    private String csrf(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((secret + ":" + token).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
