"""Read scoped Android diagnostic fields. Unknown evidence cannot establish a device state."""
import re


def field(body, name, optional=False):
    values = set(re.findall(r'(?<!\S)' + re.escape(name) + r'[ \t]*=[ \t]*([^\s,}]+)', body))
    if not values and optional:
        return None
    if len(values) != 1:
        raise ValueError(f"Could not verify Android diagnostic field {name}")
    return values.pop()


def flag(body, name, optional=False):
    value = field(body, name, optional)
    if value is None:
        return None
    if value in ('true', '1'):
        return True
    if value in ('false', '0'):
        return False
    raise ValueError(f"Unrecognized Android boolean {name}")


def section(dump, header):
    """Return direct children, excluding nested monitors and adjacent sections."""
    lines = dump.expandtabs().splitlines()
    for i, line in enumerate(lines):
        if line.strip().rstrip(':') != header:
            continue
        parent = len(line) - len(line.lstrip())
        depth = None
        children = []
        body = section_body(lines[i + 1:], parent)
        for row in body.splitlines():
            if row.strip():
                indent = len(row) - len(row.lstrip())
                if depth is None:
                    depth = indent
                if indent == depth:
                    children.append(row)
        return '\n'.join(children), body
    raise ValueError(f"Could not verify Android diagnostic section {header}")


def section_body(lines, parent):
    body = []
    for row in lines:
        if row.strip() and len(row) - len(row.lstrip()) <= parent:
            break
        body.append(row)
    return '\n'.join(body)
