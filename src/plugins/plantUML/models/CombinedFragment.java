package plugins.plantUML.models;

import java.util.ArrayList;
import java.util.List;

public class CombinedFragment {


    /*
    a fragment is a tree, e.g. for

        loop for each item
            A -> B: lookup
            opt cache enabled
                B --> A: cached
            end
        end

    the loop has one operand, which owns "lookup" and holds the opt as a nested fragment
    the opt has one operand, which owns "cached"

    positions are indexes into the importer's full message list, so the order is never lost
        an operand starts just before the message at messageIndex
        the fragment ends just before the message at endMessageIndex
    */
    private final String type; // loop, alt, opt, group ...
    private final List<Operand> operands = new ArrayList<>();
    private int endMessageIndex;

    public CombinedFragment(String type) {
        this.type = type;
    }

    public CombinedFragment(String type, String guard, int messageIndex) {
        this(type);
        addOperand(guard, messageIndex);
    }

    public List<Operand> getOperands() {
        return operands;
    }
    public Operand getCurrentOperand() {
        return operands.get(operands.size() - 1);
    }

    public void addOperand(String guard, int messageIndex) {
        operands.add(new Operand(guard, messageIndex));
    }

    public String getType() {
        return type;
    }

    public int getEndMessageIndex() {
        return endMessageIndex;
    }

    public void setEndMessageIndex(int endMessageIndex) {
        this.endMessageIndex = endMessageIndex;
    }

    public static class Operand {
        private final List<MessageData> messages = new ArrayList<>();
        private final List<CombinedFragment> fragments = new ArrayList<>();
        private final String guard;
        private final int messageIndex;

        // used by the exporter, which doesn't need guards or positions
        public Operand() {
            this("", 0);
        }

        private Operand(String guard, int messageIndex) {
            this.guard = guard == null ? "" : guard;
            this.messageIndex = messageIndex;
        }

        public List<MessageData> getMessages() {
            return messages;
        }
        public List<CombinedFragment> getFragments() {
            return fragments;
        }
        public String getGuard() {
            return guard;
        }
        public int getMessageIndex() {
            return messageIndex;
        }
    }
}
