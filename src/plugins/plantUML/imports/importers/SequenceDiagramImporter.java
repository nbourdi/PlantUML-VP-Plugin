package plugins.plantUML.imports.importers;

import com.vp.plugin.ApplicationManager;
import net.sourceforge.plantuml.sequencediagram.*;
import net.sourceforge.plantuml.sequencediagram.Reference;
import plugins.plantUML.models.*;

import java.util.*;

public class SequenceDiagramImporter extends  DiagramImporter {

    private SequenceDiagram sequenceDiagram;
    private List<ActorData> actorDatas = new ArrayList<>();
    private List<LifelineData> lifelineDatas = new ArrayList<>();
    private List<MessageData> messageDatas = new ArrayList<>();
    private List<SequenceRef> refDatas = new ArrayList<>();
    private List<NoteData> noteDatas = new ArrayList<>();

    private Deque<CombinedFragment> fragmentStack = new ArrayDeque<>();
    private List<CombinedFragment> combinedFragments = new ArrayList<>();

    // participant codes in the order plantuml declared them, so the lifelines can be kept in that order
    private List<String> participantCodes = new ArrayList<>();
    private List<ActivationData> activationDatas = new ArrayList<>();
    // the activations still open on each participant, innermost on top
    private Map<String, Deque<ActivationData>> openActivations = new HashMap<>();

    public SequenceDiagramImporter(SequenceDiagram sequenceDiagram, Map<String, SemanticsData> semanticsMap) {
        super(semanticsMap);
        this.sequenceDiagram = sequenceDiagram;
    }


    @Override
    public void extract() {

        // Lifelines, Interaction Actors
        for (Participant participant : sequenceDiagram.participants()) {
            extractParticipant(participant);
        }

        for (Event event : sequenceDiagram.events()) {
            extractEvent(event);
        }
        // anything left open (missing "end" or "deactivate") just closes after the last message
        while (!fragmentStack.isEmpty()) {
            fragmentStack.pop().setEndMessageIndex(messageDatas.size());
        }
        for (Deque<ActivationData> open : openActivations.values()) {
            while (!open.isEmpty()) {
                closeActivation(open.pop());
            }
        }
    }

    /*
    plantuml gives activate / deactivate as separate events between the messages

    activate X
        if the message just before was sent to X, that message is what started it
        otherwise it starts at the next message
        if X is already active, the new bar is nested inside the current one
    deactivate X (or destroy X)
        close X's innermost bar at the message just before
    */
    private void extractLifeEvent(LifeEvent lifeEvent) {
        if (lifeEvent.getParticipant() == null) {
            return;
        }
        String code = lifeEvent.getParticipant().getCode();
        Deque<ActivationData> open = openActivations.computeIfAbsent(code, key -> new ArrayDeque<>());

        if (lifeEvent.isActivate()) {
            MessageData last = messageDatas.isEmpty() ? null : messageDatas.get(messageDatas.size() - 1);
            ActivationData activation = new ActivationData(code, open.peek(), messageDatas.size());
            if (last != null && code.equals(last.getTargetID()) && last.getToActivation() == open.peek()) {
                activation.setStartMessageIndex(messageDatas.size() - 1);
                last.setToActivation(activation);
            }
            open.push(activation);
            activationDatas.add(activation);
        } else if (lifeEvent.isDeactivateOrDestroy() && !open.isEmpty()) {
            closeActivation(open.pop());
        }
    }

    // an activation with no messages in it still gets a small bar at the point it was opened
    private void closeActivation(ActivationData activation) {
        activation.setEndMessageIndex(Math.max(activation.getStartMessageIndex(), messageDatas.size() - 1));
    }

    private void extractEvent(Event event) {
        if (event instanceof AbstractMessage) { // Message, MessageExo
            extractMessage((AbstractMessage) event);
        } else if (event instanceof Grouping) { // fragments
            extractGrouping((Grouping) event);
        } else if (event instanceof LifeEvent) { // activate, deactivate
            extractLifeEvent((LifeEvent) event);
        } else if (event instanceof Note) {
            extractNoteEvent((Note) event); // In Sequence notes are events, can't use the entity method like with the other diagrams.
        } else if (event instanceof Reference) { // ref over
            SequenceRef ref = new SequenceRef();
            List<Participant> participants = ((Reference) event).getParticipant();
            for (Participant participant : participants) {
                ref.getParticipantCodes().add(participant.getCode());
            }
            String label = removeBrackets(((Reference) event).getStrings().toString());
            ref.setLabel(label);
            refDatas.add(ref);
        }
    }

    private void extractNoteEvent(Note note) {
        String noteContent = removeBrackets(note.getDisplay().toString()) ;
        NoteData noteData = new NoteData("note", noteContent, null);
        if (note.getParticipant() != null) {
            noteData.getParticipants().add(note.getParticipant().getCode());
        }
        if (note.getParticipant2() != null) {
            noteData.getParticipants().add(note.getParticipant2().getCode());
        }
        noteDatas.add(noteData);
    }

    private void extractGrouping(Grouping grouping) {
        switch (grouping.getType()) {
            case START: {
                CombinedFragment fragment = new CombinedFragment(
                        grouping.getTitle(), grouping.getComment(), messageDatas.size());
                if ("par2".equals(fragment.getType())) {
                    addWarning("PlantUML par2 is imported as a Visual Paradigm par fragment.");
                } else if ("group".equals(fragment.getType())) {
                    addWarning("A PlantUML group is imported as a named Visual Paradigm seq fragment.");
                }
                if (!fragmentStack.isEmpty()) {
                    // nested fragment
                    fragmentStack.peek().getCurrentOperand().getFragments().add(fragment);
                } else {
                    // level 0 fragment
                    combinedFragments.add(fragment);
                }
                fragmentStack.push(fragment);
                break;
            }
            case ELSE: {
                // new Operand
                if (!fragmentStack.isEmpty()) {
                    CombinedFragment fragment = fragmentStack.peek();
                    String guard = grouping.getComment();
                    // a bare "else" in an alt still reads better with a guard on it
                    if (guard == null && "alt".equals(fragment.getType())) {
                        guard = "else";
                    }
                    fragment.addOperand(guard, messageDatas.size());
                }
                break;
            }
            case END: {
                if (!fragmentStack.isEmpty()) {
                    fragmentStack.pop().setEndMessageIndex(messageDatas.size());
                }
                break;
            }
            default:
                break;
        }
    }

    private void extractMessage(AbstractMessage message) {
        MessageData messageData;
        String source;
        String target;
        String relationshipType = "Message";
        String labelWithoutNumbering = removeBrackets(message.getLabel().toString()) ;
        String sequenceNumber = message.getMessageNumber();
        source = message.getParticipant1().getCode();
        target = message.getParticipant2().getCode();

        messageData = new MessageData(source, target, relationshipType, labelWithoutNumbering);
        messageData.setSourceID(source);
        messageData.setTargetID(target);
        if (sequenceNumber != null) {
            messageData.setSequenceNumber(sequenceNumber.replaceAll("</?[A-Za-z][^>]*>", ""));
        }

        if (message instanceof Message) {
            if (message.getArrowConfiguration().isDotted()) messageData.setReply(true);
            if (message.isCreate()) messageData.setCreate(true);
            if (message.isDestroy() || message.getArrowConfiguration().getDressing2().name().equals("CROSSX")) {
                messageData.setDestroy(true);
            }
            if (message.getArrowConfiguration().getInclination2() != 0) {
                messageData.setDuration(message.getArrowConfiguration().getInclination2());
            }
        } else if (message instanceof  MessageExo) {

            switch (((MessageExo) message).getType()) {
                case TO_LEFT:
                case TO_RIGHT:
                    messageData.setLost(true);
                    break;
                case FROM_LEFT:
                case FROM_RIGHT:
                    messageData.setFound(true);
                    break;
            }
        }


        // the message leaves from and arrives at whatever bar is open on each end right now
        messageData.setFromActivation(currentActivation(source));
        messageData.setToActivation(currentActivation(target));

        // every message goes in the main list so the order is kept
        // if it's inside a fragment, the innermost operand it's in also owns it
        messageDatas.add(messageData);
        if (!fragmentStack.isEmpty()) {
            fragmentStack.peek().getCurrentOperand().getMessages().add(messageData);
        }
    }

    private ActivationData currentActivation(String code) {
        Deque<ActivationData> open = openActivations.get(code);
        return open == null ? null : open.peek();
    }

    private void extractParticipant(Participant participant) {
        // Extract name and type of participant
        String alias = participant.getCode();
        participantCodes.add(alias);
        String name = removeBrackets(participant.getDisplay(false).toString());
        ParticipantType participantType = participant.getType();

        if (participantType == ParticipantType.ACTOR) {
            ActorData actorData = new ActorData(name);
            actorData.setUid(alias);
            String key = name + "|InteractionActor";

            if (getSemanticsMap().containsKey(key)) {
                actorData.setSemantics(getSemanticsMap().get(key));
            }

            List<String> stereotypes = extractStereotypes(participant, actorData);
            stereotypes.forEach(actorData::addStereotype);

            actorDatas.add(actorData);
        } else {
            LifelineData lifelineData = new LifelineData(name);
            lifelineData.setAlias(alias);
            String key = name + "|InteractionLifeLine";
            if (getSemanticsMap().containsKey(key)) {
                lifelineData.setSemantics(getSemanticsMap().get(key));
            }

            List<String> stereotypes = extractStereotypes(participant, lifelineData);
            stereotypes.forEach(lifelineData::addStereotype);

            switch (participantType) {
                case BOUNDARY:
                    lifelineData.addStereotype("boundary");
                    break;
                case CONTROL:
                    lifelineData.addStereotype("control");
                    break;
                case ENTITY:
                    lifelineData.addStereotype("entity");
                    break;
                case COLLECTIONS:
                    lifelineData.addStereotype("collections");
                    break;
                case QUEUE:
                    lifelineData.addStereotype("queue");
                    break;
                case DATABASE:
                    lifelineData.addStereotype("database");
                    break;
                default:
                    break;
            }

            lifelineDatas.add(lifelineData);
        }
    }


    public List<LifelineData> getLifelineDatas() {
        return lifelineDatas;
    }

    public List<MessageData> getMessageDatas() {
        return messageDatas;
    }

    public List<ActorData> getActorDatas() {
        return actorDatas;
    }

    public List<SequenceRef> getRefDatas() {
        return refDatas;
    }

    public List<CombinedFragment> getCombinedFragments() {
        return combinedFragments;
    }

    public List<NoteData> getNoteDatas() {
        return noteDatas;
    }

    public List<String> getParticipantCodes() {
        return participantCodes;
    }

    public List<ActivationData> getActivationDatas() {
        return activationDatas;
    }
}
