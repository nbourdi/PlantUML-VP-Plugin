package plugins.plantUML.models;

/*
one activation bar from plantuml's activate / deactivate, e.g. for

    A -> B: request
    activate B
    B --> A: response
    deactivate B

B gets one activation that starts at "request" (index 0) and ends at "response" (index 1)

like CombinedFragment the positions are indexes into the importer's full message list
if B gets activated again while it's still active, the new one is nested inside the old one
*/
public class ActivationData {

    private final String participantCode;
    private final ActivationData parent;
    private int startMessageIndex;
    private int endMessageIndex = -1;

    public ActivationData(String participantCode, ActivationData parent, int startMessageIndex) {
        this.participantCode = participantCode;
        this.parent = parent;
        this.startMessageIndex = startMessageIndex;
    }

    public String getParticipantCode() {
        return participantCode;
    }

    public ActivationData getParent() {
        return parent;
    }

    // how many activations this one sits inside, used to offset nested bars
    public int getDepth() {
        return parent == null ? 0 : parent.getDepth() + 1;
    }

    public int getStartMessageIndex() {
        return startMessageIndex;
    }

    public void setStartMessageIndex(int startMessageIndex) {
        this.startMessageIndex = startMessageIndex;
    }

    public int getEndMessageIndex() {
        return endMessageIndex;
    }

    public void setEndMessageIndex(int endMessageIndex) {
        this.endMessageIndex = endMessageIndex;
    }
}
