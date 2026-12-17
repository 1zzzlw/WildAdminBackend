package com.zzzlew.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zzzlew.security.ClientIdentity;
import lombok.Builder;

import java.net.InetAddress;
import java.util.List;

public interface PresenceService {
    String CHANGE_TOPIC = "business:presence:changed";

    @Builder(toBuilder = true)
    record Client(String id, String displayName, String maskedIp, String region, long connectedAt,
                  String userId, String username, boolean editor, String sessionId, String activity,
                  String guestSessionId, String sessionOwnerId, long activityAt) {
    }

    record Snapshot(int onlineCount, List<Client> clients) {
    }

    Client connect(ClientIdentity identity, InetAddress address, JsonNode displayName);

    Client identify(Client client, JsonNode displayName);

    Client updateActivity(Client client, ClientIdentity identity, JsonNode message);

    void touch(Client client);

    void disconnect(Client client);

    Snapshot snapshot();

    ObjectNode publicSnapshot(Snapshot snapshot, boolean editor);
}
