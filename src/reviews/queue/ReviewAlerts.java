package reviews.queue;

import com.intellij.notification.*;
import com.intellij.openapi.project.Project;
import java.util.HashSet;
import java.util.Set;
import reviews.model.Pull;
import static reviews.queue.QueueRow.urgent;

// Optional Rider notifications for assigned reviews. Each deadline and revision is announced once per connection.
public final class ReviewAlerts {
    private final Project project;
    private final Set<String> seen = new HashSet<>();

    public ReviewAlerts(Project project) { this.project = project; }

    public void clear() { seen.clear(); }

    // The old row is null when the PR was not in the previous queue.
    public void check(String scope, Pull p, Pull old) {
        if (p.draft || p.reviewed) return;
        if (urgent(p)) once(scope, p, "Due for review", p.due.toString());
        if (p.newCommits || old != null && !old.head.equals(p.head)) once(scope, p, "New commits", p.head);
        if (old != null && p.comments > old.comments) show(p, "New comments");
        if (p.lastCandidate && "Build passed".equals(p.build)) once(scope, p, "Last reviewer", p.head);
    }

    private void once(String scope, Pull p, String event, String revision) {
        if (seen.add(scope + event + p.key + "/" + revision)) show(p, event);
    }

    private void show(Pull p, String event) {
        NotificationGroupManager.getInstance().getNotificationGroup("Bitbucket Reviews")
            .createNotification(event, org.jsoup.nodes.Entities.escape(p.key + "   " + p.title),
                NotificationType.INFORMATION).notify(project);
    }
}
