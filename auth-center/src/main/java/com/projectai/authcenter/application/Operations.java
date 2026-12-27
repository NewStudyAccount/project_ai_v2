package com.projectai.authcenter.application;

import java.util.Set;
import com.projectai.authcenter.config.Fingerprints;
import com.projectai.authcenter.config.Problem;
import com.projectai.authcenter.modules.audit.AuditTrail;
import com.projectai.authcenter.modules.user.Accounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import static com.projectai.authcenter.modules.audit.AuditEvent.*;

@Service
public class Operations {
    private final Accounts users;
    private final AccountChanges changes;
    private final Events events;
    private final AuditTrail audit;
    private final TransactionTemplate tx;
    private final Fingerprints tags;
    private final com.projectai.authcenter.modules.client.Clients clients;

    public Operations(Accounts users, AccountChanges changes, Events events, AuditTrail audit,
                      TransactionTemplate tx, Fingerprints tags, com.projectai.authcenter.modules.client.Clients clients) {
        this.clients = clients;
        this.users = users;
        this.changes = changes;
        this.events = events;
        this.audit = audit;
        this.tx = tx;
        this.tags = tags;
    }

    public static boolean supports(String command) {
        return Set.of("grant", "remove", "center").contains(command);
    }

    public void execute(String command, String login, String operator, String reviewer, String ticket) {
        Problem.require(supports(command));
        String ref = tags.tag("operator", operator + "|" + reviewer + "|" + ticket + "|" + command);
        try {
            Problem.require(operator.matches("[A-Za-z0-9_-]{1,64}") && ticket.matches("[A-Za-z0-9_-]{1,64}"));
            Problem.allowed(reviewer.matches("[A-Za-z0-9_-]{1,64}") && !operator.equalsIgnoreCase(reviewer));
            tx.executeWithoutResult(status -> {
                if ("center".equals(command)) {
                    var spa = clients.center(login);
                    audit.recordSuccess(events.event(Actor.OPERATOR, null, ref, Action.CLIENT_CHANGE, Target.CLIENT, spa.id(), Result.SUCCESS));
                    return;
                }
                var target = users.operatorTarget(login, command);
                if (target.active()) changes.invalidate(target.id());
                audit.recordSuccess(events.event(Actor.OPERATOR, null, ref, Action.ADMIN_CHANGE, Target.USER, target.id(), Result.SUCCESS));
            });
        } catch (RuntimeException failure) {
            audit.recordFailure(events.event(Actor.OPERATOR, null, ref, Action.ADMIN_CHANGE, Target.USER, null, Result.DENIED));
            throw failure;
        }
    }
}
