package net.mayuzumi.ams.tenant;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.statement.update.UpdateSet;

/**
 * テスト用：SQL を解析し、テナントの列（tenant_code）を持つ表のすべてが、今のテナントに絞られているかを確かめる。
 * TenantJdbc は「SQL のどこかに :tenant があるか」しか見ないので、JOIN やサブクエリーの条件の書き忘れはここで見つける。
 *
 * 絞られているとみなすのは、次のどちらかの等号でつながっている表だけ（WHERE・ON の、AND でつないだいちばん外側の条件だけを見る。
 * OR や NOT の中の条件は数えない）
 * - 別名.tenant_code = :tenant
 * - 別名.tenant_code = 絞られている表の別名.tenant_code
 * LEFT JOIN の ON の条件は、つなぐ側の表だけを絞る（左の表は絞らない）。
 * サブクエリーの中の条件は、サブクエリーの表だけを絞る（外の表を絞ることはない）。
 * 派生表（FROM (SELECT …) x）・WITH の表は、中を同じように確かめたうえで、絞られているとみなす。
 * INSERT は tenant_code に :tenant（INSERT … SELECT なら絞られた表の tenant_code）を入れていること、
 * UPDATE・ON DUPLICATE KEY UPDATE は tenant_code を書き換えていないことを確かめる。
 */
public final class TenantSqlChecker {

    private static final String TENANT_COLUMN = "tenant_code";
    private static final String TENANT_PARAM = "tenant";

    /** ams-migrate/schema-mysql84.sql で tenant_code の列がない表（どのテナントにも共通の表） */
    private static final Set<String> SHARED_TABLES = sharedTables(Path.of("../ams-migrate/schema-mysql84.sql"));

    private TenantSqlChecker() {
    }

    /** 問題の一覧（なければ空） */
    public static List<String> problems(String sql) {
        Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            return List.of("SQL を解析できません: " + firstLine(e.getMessage()));
        }
        Check check = new Check();
        check.statement(statement);
        return check.result();
    }

    static Set<String> sharedTables() {
        return SHARED_TABLES;
    }

    // CREATE TABLE ごとに、tenant_code の列があるかを見る
    private static Set<String> sharedTables(Path file) {
        String ddl;
        try {
            ddl = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> shared = new HashSet<>();
        Matcher m = Pattern.compile("(?is)CREATE TABLE\\s+(?:IF NOT EXISTS\\s+)?`?(\\w+)`?\\s*\\((.*?)\\)\\s*ENGINE").matcher(ddl);
        while (m.find()) {
            if (!Pattern.compile("(?im)^\\s*`?" + TENANT_COLUMN + "`?\\s").matcher(m.group(2)).find()) {
                shared.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        if (shared.isEmpty() || !shared.contains("t_tenant_idp_types")) {
            throw new IllegalStateException("schema-mysql84.sql から共通の表を読めません: " + shared);
        }
        return Set.copyOf(shared);
    }

    private static String firstLine(String s) {
        return s == null ? "" : s.strip().lines().findFirst().orElse("");
    }

    /** 表（FROM・JOIN に出てくる 1 つ）。label はエラーのメッセージに出す名前 */
    private static final class Node {
        final String label;

        Node(String label) {
            this.label = label;
        }
    }

    /** 1 つの SELECT（UPDATE・DELETE）の範囲。別名はこの範囲と外側の範囲から探す */
    private static final class Scope {
        final Scope parent;
        final Map<String, Node> tables = new LinkedHashMap<>();

        Scope(Scope parent) {
            this.parent = parent;
        }

        Node find(String alias) {
            for (Scope s = this; s != null; s = s.parent) {
                Node n = s.tables.get(alias);
                if (n != null) {
                    return n;
                }
            }
            return null;
        }

        boolean owns(Node node) {
            return tables.containsValue(node);
        }
    }

    private static final class Check {
        // テナントに絞られている、のもと（:tenant）
        private final Node root = new Node(":tenant");
        // from → to：from が絞られていれば to も絞られる
        private final Map<Node, List<Node>> edges = new HashMap<>();
        // 確かめる表（tenant_code のある表）
        private final List<Node> tenantTables = new ArrayList<>();
        // WITH の名前（中を確かめたので、絞られているとみなす）
        private final Set<String> withNames = new HashSet<>();
        private final List<String> problems = new ArrayList<>();

        List<String> result() {
            Set<Node> reached = new HashSet<>();
            ArrayDeque<Node> queue = new ArrayDeque<>(List.of(root));
            while (!queue.isEmpty()) {
                Node n = queue.poll();
                if (reached.add(n)) {
                    queue.addAll(edges.getOrDefault(n, List.of()));
                }
            }
            List<String> all = new ArrayList<>(problems);
            for (Node t : tenantTables) {
                if (!reached.contains(t)) {
                    all.add(t.label + " がテナントで絞られていません");
                }
            }
            return all;
        }

        private void edge(Node from, Node to) {
            edges.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
        }

        void statement(Statement statement) {
            switch (statement) {
                case Select select -> select(select, null);
                case Update update -> update(update);
                case Delete delete -> delete(delete);
                case Insert insert -> insert(insert);
                default -> problems.add("確かめられない種類の SQL です: " + statement.getClass().getSimpleName());
            }
        }

        // ---------- SELECT ----------

        void select(Select select, Scope parent) {
            withItems(select.getWithItemsList(), parent);
            switch (select) {
                case PlainSelect plain -> plainSelect(plain, parent);
                case SetOperationList set -> set.getSelects().forEach(s -> select(s, parent));
                case ParenthesedSelect p -> select(p.getSelect(), parent);
                case Values v -> expressions(v.getExpressions(), new Scope(parent));
                default -> problems.add("確かめられない SELECT です: " + select.getClass().getSimpleName());
            }
        }

        private void withItems(List<WithItem<?>> items, Scope parent) {
            if (items == null) {
                return;
            }
            for (WithItem<?> item : items) {
                if (item.getSelect() == null) {
                    problems.add("WITH の中は SELECT だけ確かめられます");
                    continue;
                }
                select(item.getSelect(), parent);
                withNames.add(item.getUnquotedAliasName().toLowerCase(Locale.ROOT));
            }
        }

        private void plainSelect(PlainSelect plain, Scope parent) {
            Scope scope = new Scope(parent);
            if (plain.getFromItem() != null) {
                fromItem(plain.getFromItem(), scope);
            }
            joins(plain.getJoins(), scope);
            condition(plain.getWhere(), scope, null);
            if (plain.getSelectItems() != null) {
                plain.getSelectItems().forEach(item -> subqueries(item.getExpression(), scope));
            }
            subqueries(plain.getHaving(), scope);
        }

        private void joins(List<Join> joins, Scope scope) {
            if (joins == null) {
                return;
            }
            for (Join join : joins) {
                if (join.isRight() || join.isFull() || join.isNatural() || join.isApply()) {
                    problems.add("RIGHT・FULL・NATURAL・APPLY の JOIN は確かめられません");
                }
                Node joined = fromItem(join.getRightItem(), scope);
                boolean left = join.isLeft();
                for (Expression on : join.getOnExpressions()) {
                    condition(on, scope, left ? joined : null);
                }
                List<Column> using = join.getUsingColumns();
                if (using != null && using.stream().anyMatch(c -> TENANT_COLUMN.equalsIgnoreCase(c.getColumnName()))) {
                    // USING (tenant_code, …)：つなぐ前の表と同じテナント
                    for (Node other : scope.tables.values()) {
                        if (other != joined) {
                            edge(other, joined);
                            if (!left) {
                                edge(joined, other);
                            }
                        }
                    }
                }
            }
        }

        /** FROM・JOIN の 1 つを範囲に登録する */
        private Node fromItem(FromItem item, Scope scope) {
            String alias = item.getAlias() == null ? null : item.getAlias().getName().toLowerCase(Locale.ROOT);
            Node node;
            switch (item) {
                case Table table -> {
                    String name = table.getName().replace("`", "").toLowerCase(Locale.ROOT);
                    node = new Node(name + (alias == null ? "" : " " + alias));
                    if (SHARED_TABLES.contains(name) || withNames.contains(name)) {
                        edge(root, node);
                    } else {
                        tenantTables.add(node);
                    }
                    if (alias == null) {
                        alias = name;
                    }
                }
                case ParenthesedSelect sub -> {
                    // 派生表：中を確かめれば、出てくる行はこのテナントのものだけ
                    select(sub.getSelect(), scope.parent);
                    node = new Node("(SELECT …) " + alias);
                    edge(root, node);
                }
                default -> {
                    problems.add("確かめられない FROM です: " + item.getClass().getSimpleName());
                    node = new Node(String.valueOf(item));
                }
            }
            if (alias != null) {
                scope.tables.put(alias, node);
            }
            return node;
        }

        // ---------- 条件 ----------

        /**
         * WHERE・ON の条件。AND でつないだいちばん外側の等号だけで、表どうしをつなぐ。
         * onlyInto が null でなければ（LEFT JOIN の ON）、その表を絞るつなぎ方だけを数える
         */
        private void condition(Expression expression, Scope scope, Node onlyInto) {
            if (expression == null) {
                return;
            }
            for (Expression term : conjuncts(expression)) {
                if (term instanceof EqualsTo eq) {
                    Node a = tenantSide(eq.getLeftExpression(), scope);
                    Node b = tenantSide(eq.getRightExpression(), scope);
                    if (a != null && b != null) {
                        link(a, b, scope, onlyInto);
                    }
                }
            }
            subqueries(expression, scope);
        }

        private void link(Node a, Node b, Scope scope, Node onlyInto) {
            // この範囲（LEFT JOIN なら、つなぐ表）の表だけを絞る。外の範囲の表は、中の条件では絞らない
            if (canRestrict(b, scope, onlyInto)) {
                edge(a, b);
            }
            if (canRestrict(a, scope, onlyInto)) {
                edge(b, a);
            }
        }

        private boolean canRestrict(Node target, Scope scope, Node onlyInto) {
            if (target == root) {
                return false;
            }
            return onlyInto != null ? target == onlyInto : scope.owns(target);
        }

        private static List<Expression> conjuncts(Expression expression) {
            List<Expression> out = new ArrayList<>();
            ArrayDeque<Expression> stack = new ArrayDeque<>(List.of(expression));
            while (!stack.isEmpty()) {
                Expression e = stack.pop();
                if (e instanceof AndExpression and) {
                    stack.push(and.getRightExpression());
                    stack.push(and.getLeftExpression());
                } else if (e instanceof Parenthesis p) {
                    stack.push(p.getExpression());
                } else if (e instanceof ExpressionList<?> list && list.size() == 1) {
                    stack.push(list.get(0));
                } else {
                    out.add(e);
                }
            }
            return out;
        }

        /** :tenant なら root、別名.tenant_code ならその表、ほかは null */
        private Node tenantSide(Expression e, Scope scope) {
            if (e instanceof JdbcNamedParameter p && TENANT_PARAM.equals(p.getName())) {
                return root;
            }
            if (e instanceof Column c && TENANT_COLUMN.equalsIgnoreCase(c.getColumnName())) {
                if (c.getTable() == null || c.getTable().getName() == null) {
                    if (scope.tables.size() == 1) {
                        return scope.tables.values().iterator().next();
                    }
                    problems.add("表の別名のない tenant_code があります（どの表のものかわかりません）");
                    return null;
                }
                String alias = c.getTable().getName().replace("`", "").toLowerCase(Locale.ROOT);
                Node n = scope.find(alias);
                if (n == null) {
                    problems.add("別名 " + alias + " の表が見つかりません");
                }
                return n;
            }
            return null;
        }

        /** 式の中のサブクエリー（EXISTS・IN・スカラー）を、この範囲の内側として確かめる */
        private void subqueries(Expression expression, Scope scope) {
            if (expression == null) {
                return;
            }
            List<Select> found = new ArrayList<>();
            expression.accept(new ExpressionVisitorAdapter<Void>() {
                @Override
                public <S> Void visit(ParenthesedSelect select, S context) {
                    found.add(select);
                    return null;
                }

                @Override
                public <S> Void visit(Select select, S context) {
                    found.add(select);
                    return null;
                }
            }, null);
            found.forEach(s -> select(s, scope));
        }

        private void expressions(ExpressionList<?> list, Scope scope) {
            if (list != null) {
                list.forEach(e -> subqueries(e, scope));
            }
        }

        // ---------- UPDATE・DELETE・INSERT ----------

        private void update(Update update) {
            withItems(update.getWithItemsList(), null);
            Scope scope = new Scope(null);
            fromItem(update.getTable(), scope);
            if (update.getFromItem() != null) {
                fromItem(update.getFromItem(), scope);
            }
            joins(update.getStartJoins(), scope);
            joins(update.getJoins(), scope);
            condition(update.getWhere(), scope, null);
            updateSets(update.getUpdateSets(), scope, "UPDATE");
        }

        private void updateSets(List<UpdateSet> sets, Scope scope, String where) {
            if (sets == null) {
                return;
            }
            for (UpdateSet set : sets) {
                for (Column c : set.getColumns()) {
                    if (TENANT_COLUMN.equalsIgnoreCase(c.getColumnName())) {
                        problems.add(where + " で tenant_code を書き換えています");
                    }
                }
                expressions(set.getValues(), scope);
            }
        }

        private void delete(Delete delete) {
            withItems(delete.getWithItemsList(), null);
            Scope scope = new Scope(null);
            if (delete.getTable() != null) {
                fromItem(delete.getTable(), scope);
            }
            if (delete.getUsingList() != null) {
                delete.getUsingList().forEach(t -> fromItem(t, scope));
            }
            joins(delete.getJoins(), scope);
            condition(delete.getWhere(), scope, null);
        }

        private void insert(Insert insert) {
            withItems(insert.getWithItemsList(), null);
            String table = insert.getTable().getName().replace("`", "").toLowerCase(Locale.ROOT);
            if (SHARED_TABLES.contains(table)) {
                problems.add("共通の表 " + table + " に書き込んでいます");
            }
            List<String> columns = insert.getColumns() == null ? List.of()
                    : insert.getColumns().stream().map(c -> c.getColumnName().toLowerCase(Locale.ROOT)).toList();
            int index = columns.indexOf(TENANT_COLUMN);
            if (index < 0) {
                problems.add("INSERT の列に tenant_code がありません: " + table);
            }
            Select source = insert.getSelect();
            if (source instanceof Values values) {
                insertValues(values, index);
            } else if (source != null) {
                select(source, null);
                if (index >= 0) {
                    insertSelect(source, index);
                }
            } else {
                problems.add("INSERT の値の書き方を確かめられません");
            }
            updateSets(insert.getDuplicateUpdateSets(), new Scope(null), "ON DUPLICATE KEY UPDATE");
        }

        // VALUES (…), (…) のどの行も、tenant_code の位置が :tenant
        private void insertValues(Values values, int index) {
            ExpressionList<?> rows = values.getExpressions();
            boolean multi = rows.stream().allMatch(r -> r instanceof ExpressionList<?>);
            List<Expression> tenantValues = new ArrayList<>();
            if (multi && !rows.isEmpty()) {
                for (Expression row : rows) {
                    ExpressionList<?> r = (ExpressionList<?>) row;
                    if (index >= 0 && index < r.size()) {
                        tenantValues.add(r.get(index));
                    }
                }
            } else if (index >= 0 && index < rows.size()) {
                tenantValues.add(rows.get(index));
            }
            for (Expression v : tenantValues) {
                if (!(v instanceof JdbcNamedParameter p && TENANT_PARAM.equals(p.getName()))) {
                    problems.add("INSERT の tenant_code が :tenant ではありません: " + v);
                }
            }
            rows.forEach(r -> subqueries(r, new Scope(null)));
        }

        // INSERT … SELECT：tenant_code の位置が :tenant か、どれかの表の tenant_code（表はすべて絞られていることを別に確かめる）
        private void insertSelect(Select source, int index) {
            List<PlainSelect> plains = new ArrayList<>();
            collectPlain(source, plains);
            for (PlainSelect plain : plains) {
                List<SelectItem<?>> items = plain.getSelectItems();
                if (index >= items.size()) {
                    problems.add("INSERT … SELECT の列の数が合いません");
                    continue;
                }
                Expression v = items.get(index).getExpression();
                boolean ok = (v instanceof JdbcNamedParameter p && TENANT_PARAM.equals(p.getName()))
                        || (v instanceof Column c && TENANT_COLUMN.equalsIgnoreCase(c.getColumnName()));
                if (!ok) {
                    problems.add("INSERT … SELECT の tenant_code が :tenant ではありません: " + v);
                }
            }
        }

        private static void collectPlain(Select select, List<PlainSelect> out) {
            switch (select) {
                case PlainSelect p -> out.add(p);
                case SetOperationList set -> set.getSelects().forEach(s -> collectPlain(s, out));
                case ParenthesedSelect p -> collectPlain(p.getSelect(), out);
                default -> {
                }
            }
        }
    }
}
