"""README.md の ER 図（Mermaid）を、スキーマの正本 db/schema-mysql84.sql から作り直す。

使い方（リポジトリのルートで）: python3 db/tools/er_diagram.py
README.md の <!-- er:start --> と <!-- er:end --> のあいだを書き換える。スキーマを変えたら実行する。

- 図は 2 枚（ログイン・ユーザー／出席）。t_tenants への参照の線は 1 枚目だけに描く（ほとんどの表が tenant_code で参照するため）
- attr_01〜attr_10 は 1 行にまとめる。Spring Session の表は入れない
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCHEMA = ROOT / "db" / "schema-mysql84.sql"
README = ROOT / "README.md"
START, END = "<!-- er:start -->", "<!-- er:end -->"
ATTR = re.compile(r"attr_\d\d$")

LOGIN = ["t_tenants", "t_tenant_idp_types", "t_tenant_idps", "t_user_roles", "t_users", "t_user_identities",
         "t_access_logs"]
ATTENDANCE = ["t_attribute_definitions", "t_attribute_values", "t_attribute_nodes", "t_students",
              "t_student_attributes", "t_lectures", "t_lecture_attributes", "t_users", "t_lecture_instructors",
              "t_lecture_periods", "t_enrollments", "t_attendance_statuses", "t_attendances"]


def parse(sql):
    tables = {}
    for m in re.finditer(r"CREATE TABLE `(\w+)` \((.*?)\n\) ENGINE[^;]*?COMMENT='([^']*)'", sql, re.S):
        name, body, comment = m.groups()
        cols, pk, fks = [], [], []
        for line in body.split("\n"):
            line = line.strip().rstrip(",")
            c = re.match(r"`(\w+)` (\w+).*?(?:COMMENT '([^']*)')?$", line)
            if c:
                cols.append(dict(name=c.group(1), type=c.group(2), comment=c.group(3) or "",
                                 nullable="NOT NULL" not in line))
                continue
            p = re.match(r"PRIMARY KEY \((.*?)\)", line)
            if p:
                pk = re.findall(r"`(\w+)`", p.group(1))
                continue
            f = re.match(r"CONSTRAINT `\w+` FOREIGN KEY \((.*?)\) REFERENCES `(\w+)`", line)
            if f:
                fks.append((re.findall(r"`(\w+)`", f.group(1)), f.group(2)))
        tables[name] = dict(cols=cols, pk=pk, fks=fks, comment=comment)
    return tables


def entity(tables, t, keys_only):
    d = tables[t]
    fk_cols = {c for cols, _ in d["fks"] for c in cols}
    out, attr_done = [f"  {t} {{"], False
    for col in d["cols"]:
        name, comment = col["name"], col["comment"]
        if ATTR.match(name):
            if attr_done:
                continue
            attr_done, name, comment = True, "attr_01_10", "属性の値（attr_01〜attr_10）"
        keys = [k for k, on in (("PK", name in d["pk"]), ("FK", name in fk_cols or name == "attr_01_10")) if on]
        if keys_only and not keys:
            continue
        line = f"    {col['type']} {name}"
        if keys:
            line += " " + ",".join(keys)
        if comment:
            line += f' "{comment}"'
        out.append(line)
    out.append("  }")
    return out


def relations(tables, names, with_tenants):
    nullable = {(t, c["name"]): c["nullable"] for t in tables for c in tables[t]["cols"]}
    out, seen = [], set()
    for t in names:
        for cols, ref in tables[t]["fks"]:
            if ref not in names or (ref == "t_tenants" and not with_tenants):
                continue
            is_attr = any(ATTR.match(c) for c in cols)
            key = (t, ref, "attr" if is_attr else tuple(cols))
            if key in seen:
                continue
            seen.add(key)
            own = [c for c in cols if c != "tenant_code"] or cols
            optional = all(nullable.get((t, c)) for c in own)
            label = "attr_01〜10" if is_attr else ", ".join(own)
            out.append(f'  {ref} {"|o" if optional else "||"}--o{{ {t} : "{label}"')
    return out


def diagram(tables, names, with_tenants, keys_only=()):
    lines = ["```mermaid", "erDiagram"] + relations(tables, names, with_tenants)
    for t in names:
        lines += entity(tables, t, t in keys_only)
    return "\n".join(lines + ["```"])


def main():
    tables = parse(SCHEMA.read_text(encoding="utf-8"))
    for t in set(LOGIN + ATTENDANCE):
        assert t in tables, f"スキーマに {t} がありません"
    body = "\n".join([
        START,
        "<!-- db/tools/er_diagram.py が db/schema-mysql84.sql から作る。手で直さない -->",
        "",
        "#### テナント・ログイン・ユーザー",
        "",
        diagram(tables, LOGIN, True),
        "",
        "#### 出席（属性・学生・講義・履修）",
        "",
        "この図では t_tenants への線を省いている（どの表も tenant_code で t_tenants を参照する）。t_users はキーだけを書いている。",
        "",
        diagram(tables, ATTENDANCE, False, keys_only=("t_users",)),
        END,
    ])
    readme = README.read_text(encoding="utf-8")
    assert readme.count(START) == 1 and readme.count(END) == 1, "README.md に ER 図の印がありません"
    head, rest = readme.split(START)
    _, tail = rest.split(END)
    README.write_text(head + body + tail, encoding="utf-8")
    print("README.md の ER 図を作り直しました")


if __name__ == "__main__":
    main()
