package plugins.plantUML.imports.creators;

import com.vp.plugin.ApplicationManager;
import com.vp.plugin.DiagramManager;
import com.vp.plugin.diagram.*;
import com.vp.plugin.diagram.connector.IMessageUIModel;
import com.vp.plugin.diagram.shape.IActivationUIModel;
import com.vp.plugin.diagram.shape.ICombinedFragmentUIModel;
import com.vp.plugin.diagram.shape.IInteractionActorUIModel;
import com.vp.plugin.diagram.shape.IInteractionLifeLineUIModel;
import com.vp.plugin.diagram.shape.IInteractionOccurrenceUIModel;
import com.vp.plugin.diagram.shape.IInteractionOperandUIModel;
import com.vp.plugin.diagram.shape.ILostFoundMessageEndShapeUIModel;
import com.vp.plugin.model.*;
import com.vp.plugin.model.factory.IModelElementFactory;
import plugins.plantUML.models.*;

import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.vp.plugin.model.factory.IModelElementFactory.MODEL_TYPE_CLASS;
import static com.vp.plugin.model.factory.IModelElementFactory.MODEL_TYPE_COMPONENT;

public class SequenceDiagramCreator extends  DiagramCreator {

    private static final int FRAGMENT_ROW_HEIGHT = 36;
    private static final int FRAGMENT_CLOSING_HEIGHT = 16;
    // gap vp leaves between the top of a fragment and its first operand, for the "alt" / "loop" tab
    private static final int OPERAND_HEADER_HEIGHT = 18;
    private static final int FRAGMENT_SIDE_PADDING = 24;

    // In case numbering isn't explicit in Puml, assume numbering in order of declaration.
    // Numbering is crucial for proper layout
    int sequenceNumberCounter = 0;
    IInteractionDiagramUIModel sequenceDiagram = (IInteractionDiagramUIModel) diagramManager.createDiagram(DiagramManager.DIAGRAM_TYPE_INTERACTION_DIAGRAM);
    IFrame rootFrame = sequenceDiagram.getRootFrame(true);
    private final Map<MessageData, IMessageUIModel> messageShapes = new HashMap<>();
    private final Map<MessageData, IShapeUIModel> lostFoundShapes = new HashMap<>();
    private final Map<ActivationData, IActivation> activationModels = new HashMap<>();
    private final Map<ActivationData, IActivationUIModel> activationShapes = new HashMap<>();

    public SequenceDiagramCreator(String diagramTitle) {
        super(diagramTitle);
        diagram = sequenceDiagram;
    }

    public void createDiagram(List<LifelineData> lifelineDatas, List<ActorData> actorDatas, List<MessageData> messageDatas,
                              List<SequenceRef> refDatas, List<CombinedFragment> fragments, List<NoteData> noteDatas,
                              List<ActivationData> activationDatas, List<String> participantCodes) {

        sequenceDiagram.setName(getDiagramTitle());
        sequenceDiagram.setAutoExtendActivations(true);

        lifelineDatas.forEach(this::createLifeline);
        actorDatas.forEach(this::createActor);
        activationDatas.forEach(this::createActivation);
        messageDatas.forEach(this::createMessage);
        refDatas.forEach(this::createRef);
        noteDatas.forEach(this::createNote);

        diagramManager.openDiagram(sequenceDiagram);
        diagramManager.layout(sequenceDiagram, DiagramManager.LAYOUT_AUTO);

        // the auto layout doesn't keep the declared order, so put the lifelines back first
        restoreParticipantOrder(participantCodes, messageDatas);

        // fragments go in after the auto layout, since they need to know where the messages ended up
        if (!fragments.isEmpty()) {
            FragmentLayout layout = new FragmentLayout(fragments, messageDatas);
            for (CombinedFragment fragment : fragments) {
                createFragment(fragment, rootFrame, null, null, layout);
            }
        }

        // bars go last, once the fragments have finished pushing messages down
        activationDatas.forEach(activation -> placeActivation(activation, messageDatas));
        IDiagramElement[] iDiagramElements = sequenceDiagram.toDiagramElementArray();

        for (IDiagramElement diagramElement : iDiagramElements) {
            diagramElement.resetCaption();
            diagramElement.resetCaptionSize();
        }
    }

    /*
    builds one fragment and everything inside it, same steps as vp's own sequence diagram sample

    create the fragment model and put it under its parent
        top level fragments go under the root frame
        nested ones go under the outer fragment and the operand they sit in
    give it one operand per plantuml branch, with the guard text if there is one
    draw the fragment box where the layout says it goes

    for each operand
        draw it inside the fragment box, from its own top down to the next operand
        move its messages into it so they stay with the box when it gets dragged
        build any nested fragments inside it the same way
    mark every lifeline that one of those messages touches as covered
    */
    private ICombinedFragment createFragment(CombinedFragment fragment, IHasChildrenBaseModelElement parent,
                                             ICombinedFragment parentFragment,
                                             IInteractionOperandUIModel parentShape, FragmentLayout layout) {
        IModelElementFactory factory = IModelElementFactory.instance();
        ICombinedFragment model = factory.createCombinedFragment();
        if (parentFragment != null) {
            parentFragment.addChild(model);
        }
        parent.addChild(model);
        model.setInteractionOperator(fragmentOperator(fragment.getType()));
        if ("group".equals(fragment.getType())) {
            model.setName(fragment.getOperands().get(0).getGuard());
        }
        List<CombinedFragment.Operand> operands = fragment.getOperands();
        List<IInteractionOperand> operandModels = new ArrayList<>();
        for (CombinedFragment.Operand operand : operands) {
            IInteractionOperand operandModel = factory.createInteractionOperand();
            model.addOperand(operandModel);
            setGuard(operandModel, operand.getGuard(), fragment.getType());
            operandModels.add(operandModel);
        }
        ICombinedFragmentUIModel shape = (ICombinedFragmentUIModel)
                diagramManager.createDiagramElement(sequenceDiagram, model);
        Rectangle bounds = layout.getBounds(fragment);
        shape.setBounds(bounds.x, bounds.y, bounds.width, bounds.height);
        if (parentShape != null) {
            parentShape.addChild(shape);
        }

        Set<IModelElement> covered = new LinkedHashSet<>();
        for (int index = 0; index < operands.size(); index++) {
            CombinedFragment.Operand operand = operands.get(index);
            IInteractionOperand operandModel = operandModels.get(index);
            IInteractionOperandUIModel operandShape =
                    (IInteractionOperandUIModel) diagramManager.createDiagramElement(sequenceDiagram, operandModel);

            // the first operand starts under the header, the last runs to the bottom of the box,
            // the others stop where the next one starts
            int top = index == 0 ? bounds.y + OPERAND_HEADER_HEIGHT : layout.getTop(operand);
            int bottom = index + 1 == operands.size()
                    ? bounds.y + bounds.height : layout.getTop(operands.get(index + 1));
            operandShape.setBounds(bounds.x, top, bounds.width, bottom - top);

            // operand shapes are left as their own shapes rather than children of the fragment shape
            // that's how vp stores the ones it draws itself, and the open diagram only draws the
            // dashed line between operands that are set up that way (vp's sample uses addChild,
            // which looks fine in exported images but loses the line in the editor)
            // the editor still only draws the line once the project has been reopened, there's
            // nothing in the open api that makes it recalculate straight after an import

            for (MessageData message : operand.getMessages()) {
                IMessageUIModel connector = messageShapes.get(message);
                if (connector != null) {
                    operandModel.addMessage((IMessage) connector.getModelElement());
                }
                collectLifeline(message.getSourceID(), covered);
                collectLifeline(message.getTargetID(), covered);
            }
            for (CombinedFragment nested : operand.getFragments()) {
                ICombinedFragment nestedModel = createFragment(nested, operandModel, model, operandShape, layout);
                covered.addAll(Arrays.asList(nestedModel.toCoveredLifeLineArray()));
            }
        }
        covered.forEach(model::addCoveredLifeLine);
        return model;
    }

    // plantuml gives the guard as plain text like "x > 0" or "[x > 0]", vp adds its own brackets
    // a group has no guard in uml, its text is used as the fragment name instead
    private void setGuard(IInteractionOperand operand, String guard, String type) {
        guard = guard.trim();
        if ("group".equals(type) || guard.isEmpty()) {
            return;
        }
        if (guard.startsWith("[") && guard.endsWith("]")) {
            guard = guard.substring(1, guard.length() - 1).trim();
        }
        if (!guard.isEmpty()) {
            IInteractionConstraint constraint = IModelElementFactory.instance().createInteractionConstraint();
            constraint.setName(guard);
            constraint.setConstraint(guard);
            operand.setGuard(constraint);
        }
    }

    /*
    vp's auto layout places the messages but knows nothing about the fragments, so this
    pushes messages down to make room for them and works out where each box goes

    every fragment needs some empty rows
        a full row above its first message for the header (loop, alt ...)
        a full row above the first message of every other operand for the dashed else line and guard
        a thinner row after its last message for the bottom edge, since there's no text there
    a few of these can land between the same two messages, e.g. an alt ending right as a loop starts

    for each fragment, outer ones first
        for each operand
            reserve the next free row before the operand's first message
            reserve rows for any fragments nested inside the operand
        reserve the next free row after the fragment's last message for the closing edge

    then go down the messages in order
        shift = height of every row reserved before this message, including ones further up
        move the message down by shift
    stretch lifelines, activations and notes by the same shifts so nothing gets cut off
    finally turn each fragment's rows into a box wide enough for all the messages inside it
    */
    private class FragmentLayout {
        // how far down its block of reserved rows each operand starts, and where each fragment closes
        private final Map<CombinedFragment.Operand, Integer> operandOffsets = new HashMap<>();
        private final Map<CombinedFragment, Integer> closingOffsets = new HashMap<>();

        // the y position each operand ends up at, and the final box for each fragment
        private final Map<CombinedFragment.Operand, Integer> operandTops = new HashMap<>();
        private final Map<CombinedFragment, Rectangle> fragmentBounds = new HashMap<>();

        // reservedHeight[i] is the total height of the rows reserved just above message i
        // the extra slot at the end is for fragments that close after the last message
        private final int[] reservedHeight;
        // where the first reserved row above message i starts, after shifting
        private final int[] boundaryY;

        FragmentLayout(List<CombinedFragment> fragments, List<MessageData> messages) {
            reservedHeight = new int[messages.size() + 1];
            boundaryY = new int[reservedHeight.length];
            for (CombinedFragment fragment : fragments) {
                reserveRows(fragment);
            }

            int[] originalY = new int[reservedHeight.length];
            int[] shifts = new int[originalY.length];
            List<Point[]> originalPoints = new ArrayList<>();
            int shift = 0;
            int nextY = 100;
            for (int index = 0; index < originalY.length; index++) {
                Point[] points = index == messages.size() ? new Point[0] : pointsOf(messages.get(index));
                originalPoints.add(Arrays.stream(points).map(Point::new).toArray(Point[]::new));

                // the slot after the last message has no points, so it sits just under the previous one
                int top = Arrays.stream(points).mapToInt(point -> point.y).min().orElse(nextY);
                originalY[index] = top;
                boundaryY[index] = top + shift - FRAGMENT_ROW_HEIGHT / 2;
                shift += reservedHeight[index];
                shifts[index] = shift;
                nextY = Arrays.stream(points).mapToInt(point -> point.y).max().orElse(top) + FRAGMENT_ROW_HEIGHT;
            }

            stretchDiagram(originalY, shifts);
            for (int index = 0; index < messages.size(); index++) {
                IMessageUIModel connector = messageShapes.get(messages.get(index));
                if (connector != null && shifts[index] != 0) {
                    connector.clearPoints();
                    for (Point point : originalPoints.get(index)) {
                        connector.addPoint(new Point(point.x, point.y + shifts[index]));
                    }
                }
            }

            for (CombinedFragment fragment : fragments) {
                placeFragment(fragment);
            }
        }

        Rectangle getBounds(CombinedFragment fragment) {
            return fragmentBounds.get(fragment);
        }

        int getTop(CombinedFragment.Operand operand) {
            return operandTops.get(operand);
        }

        // each new row goes under the ones already reserved at that spot, so they stack in source order
        private void reserveRows(CombinedFragment fragment) {
            for (CombinedFragment.Operand operand : fragment.getOperands()) {
                int index = operand.getMessageIndex();
                operandOffsets.put(operand, reservedHeight[index]);
                // the first operand sits under the "alt" / "loop" tab, so its guard needs that much more room
                boolean isFirst = operand == fragment.getOperands().get(0);
                reservedHeight[index] += FRAGMENT_ROW_HEIGHT + (isFirst ? OPERAND_HEADER_HEIGHT : 0);
                operand.getFragments().forEach(this::reserveRows);
            }
            int end = fragment.getEndMessageIndex();
            closingOffsets.put(fragment, reservedHeight[end]);
            reservedHeight[end] += FRAGMENT_CLOSING_HEIGHT;
        }

        /*
        work out the box for one fragment, nested ones first so the outer box can wrap them

        for each operand
            its top is its reserved row, measured down from the boundary above its first message
            widen the box to reach every point on its messages
            widen the box to fit every nested fragment
        add some padding on the sides so the box doesn't sit right on the lifelines
        the bottom is the fragment's closing row
        */
        private Rectangle placeFragment(CombinedFragment fragment) {
            Rectangle horizontal = null;
            for (CombinedFragment.Operand operand : fragment.getOperands()) {
                operandTops.put(operand, boundaryY[operand.getMessageIndex()] + operandOffsets.get(operand));
                for (MessageData message : operand.getMessages()) {
                    for (Point point : pointsOf(message)) {
                        horizontal = include(horizontal, new Rectangle(point.x, 0, 1, 1));
                    }
                }
                for (CombinedFragment nested : operand.getFragments()) {
                    Rectangle child = placeFragment(nested);
                    horizontal = include(horizontal, new Rectangle(child.x, 0, child.width, 1));
                }
            }

            // a fragment with no messages at all still gets drawn, just small and on the left
            if (horizontal == null) {
                int x = shapeMap.values().stream().mapToInt(IDiagramElement::getX).min().orElse(100);
                horizontal = new Rectangle(x, 0, 100, 1);
            }
            horizontal.grow(FRAGMENT_SIDE_PADDING, 0);

            int top = operandTops.get(fragment.getOperands().get(0));
            int bottom = boundaryY[fragment.getEndMessageIndex()] + closingOffsets.get(fragment)
                    + FRAGMENT_CLOSING_HEIGHT / 2;
            Rectangle bounds = new Rectangle(horizontal.x, top, horizontal.width, bottom - top);
            fragmentBounds.put(fragment, bounds);
            return bounds;
        }

        // lifelines and activations get taller, things that sit at one height (notes, refs) just move down
        private void stretchDiagram(int[] originalY, int[] shifts) {
            for (IDiagramElement element : sequenceDiagram.toDiagramElementArray()) {
                if (element instanceof IInteractionLifeLineUIModel || element instanceof IInteractionActorUIModel
                        || element.getModelElement() instanceof IActivation) {
                    int top = element.getY();
                    int bottom = top + element.getHeight();
                    int movedTop = shiftedY(top, originalY, shifts);
                    int movedBottom = shiftedY(bottom, originalY, shifts);
                    if (movedTop != top || movedBottom != bottom) {
                        element.setBounds(element.getX(), movedTop, element.getWidth(), movedBottom - movedTop);
                    }
                } else if (element instanceof ILostFoundMessageEndShapeUIModel
                        || element instanceof IInteractionOccurrenceUIModel
                        || element.getModelElement() instanceof INOTE) {
                    element.setY(shiftedY(element.getY(), originalY, shifts));
                }
            }
        }

        // find the last message that started above y and use its shift
        private int shiftedY(int y, int[] originalY, int[] shifts) {
            for (int index = originalY.length - 1; index >= 0; index--) {
                if (y >= originalY[index]) {
                    return y + shifts[index];
                }
            }
            return y;
        }
    }

    /*
    vp's open api only lets lifelines hold activations, not actors, so bars on an actor are skipped
    and vp draws its own for those
    a nested bar goes inside its parent bar, a normal one goes straight on the lifeline
    */
    private void createActivation(ActivationData activationData) {
        IModelElement owner = elementMap.get(activationData.getParticipantCode());
        if (!(owner instanceof IInteractionLifeLine)) {
            return;
        }
        IActivation activation = IModelElementFactory.instance().createActivation();
        IActivation parent = activationModels.get(activationData.getParent());
        if (parent != null) {
            parent.addActivation(activation);
        } else {
            ((IInteractionLifeLine) owner).addActivation(activation);
        }
        activationModels.put(activationData, activation);
        activationShapes.put(activationData,
                (IActivationUIModel) diagramManager.createDiagramElement(sequenceDiagram, activation));
    }

    /*
    sizes one activation bar from the messages it starts and ends at

    the bar sits on the middle of its lifeline, nested bars move a bit right each level
    the top is the highest point of the first message, the bottom is the lowest point of the last one
    a bar that starts and ends on the same message still gets a little height so it can be seen
    */
    private void placeActivation(ActivationData activationData, List<MessageData> messages) {
        IActivationUIModel shape = activationShapes.get(activationData);
        IDiagramElement lifeline = shapeMap.get(elementMap.get(activationData.getParticipantCode()));
        if (shape == null || lifeline == null || messages.isEmpty()) {
            return;
        }
        int start = Math.min(activationData.getStartMessageIndex(), messages.size() - 1);
        int end = Math.min(Math.max(activationData.getEndMessageIndex(), start), messages.size() - 1);
        Point[] first = pointsOf(messages.get(start));
        Point[] last = pointsOf(messages.get(end));
        if (first.length == 0 || last.length == 0) {
            return;
        }
        int top = Arrays.stream(first).mapToInt(point -> point.y).min().getAsInt();
        int bottom = Math.max(Arrays.stream(last).mapToInt(point -> point.y).max().getAsInt(), top + 20);
        int x = lifeline.getX() + lifeline.getWidth() / 2 - IActivationUIModel.BODY_WIDTH / 2
                + activationData.getDepth() * IActivationUIModel.BODY_WIDTH / 2;
        shape.setBounds(x, top - 4, IActivationUIModel.BODY_WIDTH, bottom - top + 8);
    }

    /*
    vp's auto layout can swap lifelines around, so this puts them back in plantuml's order

    take the centre x of every lifeline vp placed, sorted left to right
    give the first declared participant the first centre, the second the second and so on
    for each message
        move its first point by however far its sender moved
        move its last point by however far its receiver moved
        a message to itself just moves with its lifeline
    lost / found end points move with the lifeline on the other end
    */
    private void restoreParticipantOrder(List<String> participantCodes, List<MessageData> messages) {
        List<IDiagramElement> shapes = new ArrayList<>();
        for (String code : participantCodes) {
            IDiagramElement shape = shapeMap.get(elementMap.get(code));
            if (shape != null) {
                shapes.add(shape);
            }
        }
        List<Integer> centres = new ArrayList<>();
        shapes.forEach(shape -> centres.add(shape.getX() + shape.getWidth() / 2));
        centres.sort(null);

        // work out every distance before moving anything, so the centres don't change underneath us
        Map<IDiagramElement, Integer> distances = new HashMap<>();
        for (int index = 0; index < shapes.size(); index++) {
            IDiagramElement shape = shapes.get(index);
            distances.put(shape, centres.get(index) - (shape.getX() + shape.getWidth() / 2));
        }
        if (distances.values().stream().allMatch(distance -> distance == 0)) {
            return;
        }
        distances.forEach((shape, distance) -> shape.setX(shape.getX() + distance));

        for (MessageData message : messages) {
            IMessageUIModel connector = messageShapes.get(message);
            Point[] points = pointsOf(message);
            if (connector == null || points.length == 0) {
                continue;
            }
            int senderMoved = distanceMoved(message.getSourceID(), distances);
            int receiverMoved = distanceMoved(message.getTargetID(), distances);
            if (message.isFound()) {
                senderMoved = receiverMoved;
            } else if (message.isLost()) {
                receiverMoved = senderMoved;
            }

            connector.clearPoints();
            for (int index = 0; index < points.length; index++) {
                boolean isLastPoint = index == points.length - 1 && points.length > 1;
                // a message to itself loops out and back, so every point goes with the one lifeline
                int distance = isLastPoint && !message.getSourceID().equals(message.getTargetID())
                        ? receiverMoved : senderMoved;
                connector.addPoint(new Point(points[index].x + distance, points[index].y));
            }

            IShapeUIModel endShape = lostFoundShapes.get(message);
            if (endShape != null) {
                endShape.setX(endShape.getX() + (message.isFound() ? receiverMoved : senderMoved));
            }
        }
    }

    private int distanceMoved(String code, Map<IDiagramElement, Integer> distances) {
        IDiagramElement shape = shapeMap.get(elementMap.get(code));
        Integer distance = shape == null ? null : distances.get(shape);
        return distance == null ? 0 : distance;
    }

    private Point[] pointsOf(MessageData message) {
        IMessageUIModel connector = messageShapes.get(message);
        Point[] points = connector == null ? null : connector.getPoints();
        return points == null ? new Point[0] : points;
    }

    private void collectLifeline(String code, Set<IModelElement> covered) {
        IModelElement model = elementMap.get(code);
        if (model instanceof IInteractionLifeLine || model instanceof IInteractionActor) {
            covered.add(model);
        }
    }

    private Rectangle include(Rectangle bounds, Rectangle next) {
        return bounds == null ? new Rectangle(next) : bounds.union(next);
    }

    // vp has no group or par2, so group becomes a named seq and par2 becomes par
    private String fragmentOperator(String type) {
        switch (type) {
            case "alt": return ICombinedFragment.INTERACTION_OPERATOR_ALT;
            case "opt": return ICombinedFragment.INTERACTION_OPERATOR_OPT;
            case "loop": return ICombinedFragment.INTERACTION_OPERATOR_LOOP;
            case "par":
            case "par2": return ICombinedFragment.INTERACTION_OPERATOR_PAR;
            case "break": return ICombinedFragment.INTERACTION_OPERATOR_BREAK;
            case "critical": return ICombinedFragment.INTERACTION_OPERATOR_CRITICAL;
            default: return ICombinedFragment.INTERACTION_OPERATOR_SEQ;
        }
    }

    private void createRef(SequenceRef refData) {
        IInteractionOccurrence refModel = IModelElementFactory.instance().createInteractionOccurrence();
        rootFrame.addChild(refModel);
        refModel.setName(refData.getLabel());
        for (String coverLifelineCode : refData.getParticipantCodes()) {
            IModelElement lifelineOrActorModel = elementMap.get(coverLifelineCode);
            refModel.addCoveredLifeLine(lifelineOrActorModel);
        }
        IInteractionOccurrenceUIModel refShape = (IInteractionOccurrenceUIModel) diagramManager.createDiagramElement(sequenceDiagram, refModel);
        for (IModelElement coveredModel : refModel.toCoveredLifeLineArray()) {
            refShape.addChild((IShapeUIModel) shapeMap.get(coveredModel));
        }
        refShape.fitSize();
     }

    private void createMessage(MessageData messageData) {

        IMessage messageModel = IModelElementFactory.instance().createMessage();
        messageModel.setName(messageData.getName());
        sequenceNumberCounter++;
        if (messageData.getSequenceNumber() != null) messageModel.setSequenceNumber(messageData.getSequenceNumber());
        else messageModel.setSequenceNumber(String.valueOf(sequenceNumberCounter));

        String fromCode = messageData.getSourceID();
        String toCode = messageData.getTargetID();
        IModelElement fromElement = elementMap.get(fromCode);
        IModelElement toElement = elementMap.get(toCode);
        checkForCallOperation(toElement, messageModel, messageData);
        IShapeUIModel fromShape = (IShapeUIModel) shapeMap.get(fromElement);
        IShapeUIModel toShape = (IShapeUIModel) shapeMap.get(toElement);
        if (messageData.isFound()) {
            fromShape = (ILostFoundMessageEndShapeUIModel) sequenceDiagram.createDiagramElement(
                    IInteractionDiagramUIModel.SHAPETYPE_LOST_FOUND_MESSAGE_END);
            lostFoundShapes.put(messageData, fromShape);
        } else {
            messageModel.setFrom(fromElement);
        }
        if (messageData.isLost()) {
            toShape = (ILostFoundMessageEndShapeUIModel) sequenceDiagram.createDiagramElement(
                    IInteractionDiagramUIModel.SHAPETYPE_LOST_FOUND_MESSAGE_END);
            lostFoundShapes.put(messageData, toShape);
        } else {
            messageModel.setTo(toElement);
        }

        // messages are deliberately not attached to their bars with setFromActivation / setToActivation
        // when they are, vp treats them as nested calls, renumbers them 1.1, 1.1.1 ... over plantuml's
        // numbering and adds extra bars of its own, so the bars are just drawn in the right place instead
        handleActionTypes(messageData, messageModel);
        IMessageUIModel connector = (IMessageUIModel) diagramManager.createConnector(
                sequenceDiagram, messageModel, fromShape, toShape, null);
        messageShapes.put(messageData, connector);
    }

    private void handleActionTypes(MessageData messageData, IMessage messageModel) {
        if (messageData.isCreate()) {
            messageModel.setType(IMessage.TYPE_CREATE_MESSAGE);
            messageModel.setActionType(IModelElementFactory.instance().createActionTypeCreate());
        } else if (messageData.isReply())
            messageModel.setActionType(IModelElementFactory.instance().createActionTypeReturn());
        else if (messageData.isDestroy()) {
            messageModel.setActionType(IModelElementFactory.instance().createActionTypeDestroy());
        }
        else if (messageData.isRecursive()) {
            messageModel.setType(IMessage.TYPE_RECURSIVE_MESSAGE);
        }
        else if (messageData.isDuration()) {
            messageModel.setType(IMessage.TYPE_DURATION_MESSAGE);
            messageModel.setDurationHeight(messageData.getDurationHeight());
        }
    }

    private void checkForCallOperation(IModelElement toElement, IMessage messageModel, MessageData messageData) {
        // If the message is being sent to a lifeline with a base classifier, search in the classifier's operations for a possible call to them.
        if (toElement instanceof IInteractionLifeLine) {
            IModelElement baseClassifierModel = ((IInteractionLifeLine) toElement).getBaseClassifierAsModel();

            if (baseClassifierModel != null) {
                IActionTypeCall callAction = findMatchingOperation(baseClassifierModel, messageData.getName());
                if (callAction != null) {
                    messageModel.setActionType(callAction);
                    messageModel.setName(""); // Unset the label for the message as it will be set by the operation name
                }
            }
        }
    }

    private IActionTypeCall findMatchingOperation(IModelElement baseClassifierModel, String operationName) {
        List<IOperation> operations = new ArrayList<>();

        if (baseClassifierModel instanceof IComponent) {
            operations.addAll(Arrays.asList(((IComponent) baseClassifierModel).toOperationArray()));
        } else if (baseClassifierModel instanceof IClass) {
            operations.addAll(Arrays.asList(((IClass) baseClassifierModel).toOperationArray()));
        }

        for (IOperation operation : operations) {
            if (operation.getName().equals(operationName) ||
                    (operationName.startsWith(operation.getName()) &&
                            operationName.endsWith("()") &&
                            operationName.substring(0, operationName.length() - 2).equals(operation.getName()))) {


                IActionTypeCall callAction = IModelElementFactory.instance().createActionTypeCall();
                    callAction.setOperation(operation);
                    return callAction;
            }
        }
        return null; // No matching operation found
    }

    private void createActor(ActorData actorData) {

        IInteractionActor actorModel = IModelElementFactory.instance().createInteractionActor();
        rootFrame.addChild(actorModel);
        checkAndSettleNameConflict(actorData.getName(), "InteractionActor");
        actorModel.setName(actorData.getName());
        elementMap.put(actorData.getUid(), actorModel);

        putInSemanticsMap(actorModel, actorData);
        IInteractionActorUIModel actorShape = (IInteractionActorUIModel) diagramManager.createDiagramElement(sequenceDiagram, actorModel);
        shapeMap.put(actorModel, actorShape);
        actorShape.setY(50);
    }

    private void createLifeline(LifelineData lifelineData) {
        IInteractionLifeLine lifelineModel = IModelElementFactory.instance().createInteractionLifeLine();
        rootFrame.addChild(lifelineModel);

        /*
         * Lifelines can have Base Classifiers (components or classes)
         * If the name of the Puml participant matches a component or class we assign the element as the classifier
         */
        IModelElement[] allComponentsAndClasses = project.toAllLevelModelElementArray(new String[]{MODEL_TYPE_COMPONENT, MODEL_TYPE_CLASS});
        IModelElement baseClassifier = Arrays.stream(allComponentsAndClasses)
                .filter(element -> element instanceof IComponent && element.getName().equals(lifelineData.getName()))
                .findFirst()
                .orElseGet(() ->
                        Arrays.stream(allComponentsAndClasses)
                                .filter(element -> element instanceof IClass && element.getName().equals(lifelineData.getName()))
                                .findFirst()
                                .orElse(null)
                );

        if (baseClassifier != null) {
            lifelineModel.setBaseClassifier(baseClassifier);
        }

        lifelineModel.setName(lifelineData.getName());
        elementMap.put(lifelineData.getAlias(), lifelineModel);
        putInSemanticsMap(lifelineModel, lifelineData);
        lifelineData.getStereotypes().forEach(lifelineModel::addStereotype);

        IInteractionLifeLineUIModel lifelineShape = (IInteractionLifeLineUIModel) diagramManager.createDiagramElement(sequenceDiagram, lifelineModel);
        shapeMap.put(lifelineModel, lifelineShape);
        lifelineShape.setY(50); // avoiding lifelines stuck at the very top
    }
}
