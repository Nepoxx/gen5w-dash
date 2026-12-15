package gen5w.dash;

import java.util.LinkedHashSet;
import java.util.Set;

/** Small arithmetic expression language for derived signals: + - * / ^, parentheses, abs/min/max/sqrt/pow/clamp, gt/lt/if (conditions: 1 = true) nan() (no value) and coalesce(a, b). */
public abstract class Expr {
    public interface Resolver { double get(String name); }

    public abstract double eval(Resolver r);
    abstract void collect(Set<String> names);

    public Set<String> names() {
        Set<String> out = new LinkedHashSet<>();
        collect(out);
        return out;
    }

    public static Expr parse(String text) {
        Parser p = new Parser(text);
        Expr e = p.expr();
        p.skip();
        if (p.pos != text.length()) throw p.error("unexpected '" + text.charAt(p.pos) + "'");
        return e;
    }

    private static final class Num extends Expr {
        final double v;
        Num(double v) { this.v = v; }
        @Override public double eval(Resolver r) { return v; }
        @Override void collect(Set<String> n) {}
    }

    private static final class Var extends Expr {
        final String name;
        Var(String name) { this.name = name; }
        @Override public double eval(Resolver r) { return r.get(name); }
        @Override void collect(Set<String> n) { n.add(name); }
    }

    private static final class Bin extends Expr {
        final char op;
        final Expr a, b;
        Bin(char op, Expr a, Expr b) { this.op = op; this.a = a; this.b = b; }
        @Override public double eval(Resolver r) {
            double x = a.eval(r), y = b.eval(r);
            switch (op) {
                case '+': return x + y;
                case '-': return x - y;
                case '*': return x * y;
                case '/': return y == 0 ? Double.NaN : x / y;
                default: return Math.pow(x, y);
            }
        }
        @Override void collect(Set<String> n) { a.collect(n); b.collect(n); }
    }

    private static final class Neg extends Expr {
        final Expr a;
        Neg(Expr a) { this.a = a; }
        @Override public double eval(Resolver r) { return -a.eval(r); }
        @Override void collect(Set<String> n) { a.collect(n); }
    }

    private static final class Call extends Expr {
        final String fn;
        final Expr[] args;
        Call(String fn, Expr[] args) { this.fn = fn; this.args = args; }
        @Override public double eval(Resolver r) {
            double[] v = new double[args.length];
            for (int i = 0; i < v.length; i++) v[i] = args[i].eval(r);
            switch (fn) {
                case "abs": return Math.abs(v[0]);
                case "sqrt": return v[0] < 0 ? Double.NaN : Math.sqrt(v[0]);
                case "min": return Math.min(v[0], v[1]);
                case "max": return Math.max(v[0], v[1]);
                case "pow": return Math.pow(v[0], v[1]);
                case "gt": return Double.isNaN(v[0]) || Double.isNaN(v[1]) ? Double.NaN : v[0] > v[1] ? 1 : 0;
                case "lt": return Double.isNaN(v[0]) || Double.isNaN(v[1]) ? Double.NaN : v[0] < v[1] ? 1 : 0;
                case "if": return Double.isNaN(v[0]) ? Double.NaN : v[0] != 0 ? v[1] : v[2];   // if(cond, then, else); NaN cond -> NaN
                case "nan": return Double.NaN;
                case "coalesce": return Double.isNaN(v[0]) ? v[1] : v[0];   // first argument that has a value
                default: return Math.max(v[1], Math.min(v[2], v[0])); // clamp(x, lo, hi)
            }
        }
        @Override void collect(Set<String> n) { for (Expr e : args) e.collect(n); }
    }

    private static int arity(String fn) {
        switch (fn) {
            case "nan": return 0;
            case "abs": case "sqrt": return 1;
            case "min": case "max": case "pow": case "gt": case "lt": case "coalesce": return 2;
            case "clamp": case "if": return 3;
            default: return -1;
        }
    }

    private static final class Parser {
        final String s;
        int pos;
        Parser(String s) { this.s = s; }

        IllegalArgumentException error(String msg) {
            return new IllegalArgumentException("expression \"" + s + "\": " + msg + " at " + pos);
        }

        void skip() { while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++; }

        boolean eat(char c) {
            skip();
            if (pos < s.length() && s.charAt(pos) == c) { pos++; return true; }
            return false;
        }

        Expr expr() {
            Expr left = term();
            while (true) {
                if (eat('+')) left = new Bin('+', left, term());
                else if (eat('-')) left = new Bin('-', left, term());
                else return left;
            }
        }

        Expr term() {
            Expr left = unary();
            while (true) {
                if (eat('*')) left = new Bin('*', left, unary());
                else if (eat('/')) left = new Bin('/', left, unary());
                else return left;
            }
        }

        Expr unary() {
            if (eat('-')) return new Neg(unary());
            if (eat('+')) return unary();
            return power();
        }

        Expr power() {
            Expr base = atom();
            if (eat('^')) return new Bin('^', base, unary());
            return base;
        }

        Expr atom() {
            skip();
            if (pos >= s.length()) throw error("unexpected end");
            char c = s.charAt(pos);
            if (c == '(') {
                pos++;
                Expr e = expr();
                if (!eat(')')) throw error("missing ')'");
                return e;
            }
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) pos++;
                if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                    int save = pos++;
                    if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                    if (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                        while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
                    } else pos = save;
                }
                try { return new Num(Double.parseDouble(s.substring(start, pos))); }
                catch (NumberFormatException e) { throw error("bad number"); }
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || s.charAt(pos) == '_' || s.charAt(pos) == '.')) pos++;
                String id = s.substring(start, pos);
                skip();
                if (pos < s.length() && s.charAt(pos) == '(') {
                    int want = arity(id);
                    if (want < 0) throw error("unknown function " + id);
                    pos++;
                    Expr[] args = new Expr[want];
                    for (int i = 0; i < want; i++) {
                        if (i > 0 && !eat(',')) throw error(id + " needs " + want + " arguments");
                        args[i] = expr();
                    }
                    if (!eat(')')) throw error(id + " needs " + want + " arguments");
                    return new Call(id, args);
                }
                return new Var(id);
            }
            throw error("unexpected '" + c + "'");
        }
    }
}
