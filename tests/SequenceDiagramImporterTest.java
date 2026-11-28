import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import net.sourceforge.plantuml.SourceStringReader;
import net.sourceforge.plantuml.sequencediagram.SequenceDiagram;
import plugins.plantUML.imports.importers.SequenceDiagramImporter;
import plugins.plantUML.models.ActivationData;
import plugins.plantUML.models.CombinedFragment;
import plugins.plantUML.models.MessageData;

/*
checks the plantuml side of sequence diagram import without needing visual paradigm open

to run it from the repo root
    compile everything in src and tests against lib/plantuml.jar and <vp install>/lib/*
    run SequenceDiagramImporterTest with the same classpath plus the compiled classes
*/
public class SequenceDiagramImporterTest {
    public static void main(String[] args) throws IOException {
        testFlatDiagram();
        testNestedFragments();
        testEmptyOperands();
        testGroupAndUnclosedFragment();
        testActivations();
        System.out.println("SequenceDiagramImporter regression tests passed");
    }

    private static void testFlatDiagram() {
        SequenceDiagramImporter importer = extract(
                "actor User", "participant Service",
                "User -> Service: request", "Service --> User: response");
        expect(importer.getCombinedFragments().isEmpty(), "A flat diagram has no fragments");
        expect(importer.getMessageDatas().size() == 2, "A flat diagram retains both messages");
        expect(importer.getMessageDatas().get(1).isReply(), "A dashed reply remains a reply");
    }

    private static void testNestedFragments() throws IOException {
        byte[] fixture = Files.readAllBytes(Paths.get("tests/fixtures/nested-sequence-fragments.puml"));
        SequenceDiagramImporter importer = extractSource(new String(fixture, StandardCharsets.UTF_8));
        List<MessageData> messages = importer.getMessageDatas();
        String[] names = {"begin", "lookup", "cached", "finish loop", "success", "retry", "failed", "done"};
        expect(messages.size() == names.length, "Every message appears exactly once");
        for (int index = 0; index < names.length; index++) {
            expect(names[index].equals(messages.get(index).getName()), "Source order at message " + index);
            expect(Integer.toString(index + 1).equals(messages.get(index).getSequenceNumber()),
                    "Autonumber at message " + index);
        }
        List<CombinedFragment> fragments = importer.getCombinedFragments();
        expect(fragments.size() == 2, "Only the loop and alt are top-level fragments");
        CombinedFragment.Operand loop = operand(fragments.get(0), "loop", 0, "for each item", 1);
        expect(loop.getMessages().size() == 2 && loop.getMessages().get(1) == messages.get(3),
                "The loop owns both direct messages");
        CombinedFragment.Operand cache = operand(loop.getFragments().get(0), "opt", 0, "cache enabled", 2);
        expect(cache.getMessages().get(0) == messages.get(2), "The opt owns the cached reply");

        CombinedFragment alt = fragments.get(1);
        expect(alt.getOperands().size() == 3, "The alt retains both else branches");
        expect(operand(alt, "alt", 0, "success", 4).getMessages().get(0) == messages.get(4),
                "The initial operand owns the success reply");
        CombinedFragment.Operand retry = operand(alt, "alt", 1, "needs retry", 5);
        expect(retry.getMessages().isEmpty() && retry.getFragments().size() == 1,
                "The nested retry opt belongs to the first else operand");
        expect(operand(retry.getFragments().get(0), "opt", 0, "retry allowed", 5).getMessages().get(0)
                == messages.get(5), "The retry opt owns the retry message");
        expect(operand(alt, "alt", 2, "failure", 6).getMessages().get(0) == messages.get(6),
                "The final operand owns the failure reply");
        expect(alt.getEndMessageIndex() == 7, "The trailing message is after the alt");

        Set<MessageData> grouped = Collections.newSetFromMap(new IdentityHashMap<MessageData, Boolean>());
        for (CombinedFragment fragment : fragments) {
            checkOwnership(fragment, grouped);
        }
        expect(grouped.size() == 6 && !grouped.contains(messages.get(0)) && !grouped.contains(messages.get(7)),
                "Each grouped message belongs to exactly one operand");
    }

    private static void testEmptyOperands() {
        SequenceDiagramImporter importer = extract(
                "participant A", "participant B", "alt empty",
                "else", "else has message", "A -> B: work", "end",
                "opt empty at end", "end");
        CombinedFragment alt = importer.getCombinedFragments().get(0);
        expect(operand(alt, "alt", 0, "empty", 0).getMessages().isEmpty(), "Empty first operand is retained");
        expect(operand(alt, "alt", 1, "else", 0).getMessages().isEmpty(), "Bare else operand is retained");
        expect(operand(alt, "alt", 2, "has message", 0).getMessages().size() == 1, "Final branch has its message");
        CombinedFragment emptyOpt = importer.getCombinedFragments().get(1);
        expect(operand(emptyOpt, "opt", 0, "empty at end", 1).getMessages().isEmpty(),
                "A fragment after the last message is retained");
        expect(emptyOpt.getEndMessageIndex() == 1, "The empty trailing fragment has a closing boundary");
    }

    private static void testGroupAndUnclosedFragment() {
        SequenceDiagramImporter importer = extract(
                "participant A", "participant B",
                "group setup", "A -> B: connect", "end",
                "loop forever", "A -> B: ping");
        List<CombinedFragment> fragments = importer.getCombinedFragments();
        expect(fragments.size() == 2, "Group and loop are both top-level fragments");
        expect(operand(fragments.get(0), "group", 0, "setup", 0).getMessages().size() == 1,
                "The group keeps its label and message");
        expect(operand(fragments.get(1), "loop", 0, "forever", 1).getMessages().size() == 1,
                "The unclosed loop still owns its message");
        expect(fragments.get(1).getEndMessageIndex() == 2, "An unclosed fragment ends after the last message");
    }

    private static void testActivations() {
        SequenceDiagramImporter importer = extract(
                "participant C", "participant A", "participant B",
                "A -> B: request", "activate B",
                "B -> C: lookup", "activate C",
                "C --> B: result", "deactivate C",
                "B -> B: check",
                "B --> A: response", "deactivate B",
                "A -> B: again", "activate B", "activate B",
                "B --> A: done", "deactivate B");
        expect(importer.getParticipantCodes().equals(Arrays.asList("C", "A", "B")),
                "Participants keep their declared order");

        List<ActivationData> activations = importer.getActivationDatas();
        List<MessageData> messages = importer.getMessageDatas();
        expect(activations.size() == 4, "Every activate makes one activation");
        ActivationData first = activation(activations.get(0), "B", 0, 4, null);
        ActivationData lookup = activation(activations.get(1), "C", 1, 2, null);
        ActivationData second = activation(activations.get(2), "B", 5, 6, null);
        ActivationData nested = activation(activations.get(3), "B", 5, 6, second);

        expect(messages.get(0).getFromActivation() == null && messages.get(0).getToActivation() == first,
                "The request starts B's first activation");
        expect(messages.get(1).getFromActivation() == first && messages.get(1).getToActivation() == lookup,
                "The lookup goes from B's bar to C's bar");
        expect(messages.get(2).getFromActivation() == lookup && messages.get(2).getToActivation() == first,
                "The result comes back from C's bar to B's bar");
        expect(messages.get(3).getFromActivation() == first && messages.get(3).getToActivation() == first,
                "A self message stays on the same bar");
        expect(messages.get(4).getFromActivation() == first && messages.get(4).getToActivation() == null,
                "The response leaves B's bar");
        expect(messages.get(5).getToActivation() == nested, "A double activate links to the inner bar");
        expect(messages.get(6).getFromActivation() == nested, "The unclosed outer bar still holds the inner one");
    }

    private static ActivationData activation(ActivationData activation, String code, int start, int end,
                                             ActivationData parent) {
        expect(code.equals(activation.getParticipantCode()), "Expected activation on " + code);
        expect(start == activation.getStartMessageIndex(), "Activation on " + code + " starts at " + start
                + ", got " + activation.getStartMessageIndex());
        expect(end == activation.getEndMessageIndex(), "Activation on " + code + " ends at " + end
                + ", got " + activation.getEndMessageIndex());
        expect(parent == activation.getParent(), "Activation on " + code + " has the right parent");
        return activation;
    }

    private static CombinedFragment.Operand operand(CombinedFragment fragment, String type, int index,
                                                     String guard, int messageIndex) {
        expect(type.equals(fragment.getType()), "Expected fragment type " + type);
        CombinedFragment.Operand operand = fragment.getOperands().get(index);
        expect(guard.equals(operand.getGuard()), "Expected guard " + guard + ", got " + operand.getGuard());
        expect(messageIndex == operand.getMessageIndex(), "Operand starts at message index " + messageIndex);
        return operand;
    }

    private static void checkOwnership(CombinedFragment fragment, Set<MessageData> grouped) {
        for (CombinedFragment.Operand operand : fragment.getOperands()) {
            for (MessageData message : operand.getMessages()) {
                expect(grouped.add(message), "Duplicate operand ownership for " + message.getName());
            }
            for (CombinedFragment nested : operand.getFragments()) {
                checkOwnership(nested, grouped);
            }
        }
    }

    private static SequenceDiagramImporter extract(String... lines) {
        return extractSource("@startuml\n" + String.join("\n", lines) + "\n@enduml");
    }

    private static SequenceDiagramImporter extractSource(String source) {
        SequenceDiagram diagram = (SequenceDiagram) new SourceStringReader(source).getBlocks().get(0).getDiagram();
        SequenceDiagramImporter importer = new SequenceDiagramImporter(diagram, Collections.emptyMap());
        importer.extract();
        return importer;
    }

    private static void expect(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
