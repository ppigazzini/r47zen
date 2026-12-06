"""Evaluate a workflow expression as the GitHub Actions runner evaluates it.

A contract that reads a `${{ }}` expression as text answers a question about its
spelling. `evaluate` reads it instead, over a context the contract builds, the
results and outputs of the jobs a job needs, and a form it does not read fails
rather than reading as true.
"""

from __future__ import annotations

import ast
import functools
import re
from collections.abc import Mapping
from typing import Final

# A context's property as an expression spells it, read by name.
_CONTEXT_PROPERTY: Final = re.compile(
    r"\b(needs|matrix|env|steps|inputs|github|vars)\.([\w-]+)",
)

# The expression language's named literals, which Python reads as names.
_LITERALS: Final = {"true": True, "false": False, "null": None}

# The status functions the workflows call, as they answer on a run nobody
# canceled. A status function not listed is a form `evaluate` refuses.
_STATUS: Final = {"always": True}


def spelled_in_python(expression: str) -> str:
    """Spell a workflow expression in Python's grammar, keeping its sense.

    The operators become Python's, and a context's property is read by index,
    since a name with a hyphen, `needs.upstream-release-gate`, is a subtraction
    to Python.
    """
    text = expression.strip().removeprefix("${{").removesuffix("}}")
    text = re.sub(_CONTEXT_PROPERTY, r"\1['\2']", text)
    text = text.replace("&&", " and ").replace("||", " or ")
    return " ".join(re.sub(r"!(?!=)", " not ", text).split())


def _unread(node: ast.expr, expression: str) -> AssertionError:
    """Return the refusal of a form `evaluate` does not read."""
    message = f"cannot read {ast.unparse(node)!r} in {expression!r}"
    return AssertionError(message)


def _leaf(node: ast.expr, context: Mapping[str, object], expression: str) -> object:
    """Read a literal, a property of the context, or a status function."""
    if isinstance(node, ast.Constant):
        return node.value
    if isinstance(node, ast.Name):
        if node.id in _LITERALS:
            return _LITERALS[node.id]
        return context.get(node.id, "")
    if isinstance(node, ast.Attribute | ast.Subscript):
        owner = _leaf(node.value, context, expression)
        key = (
            node.attr
            if isinstance(node, ast.Attribute)
            else _leaf(node.slice, context, expression)
        )
        return owner.get(key, "") if isinstance(owner, Mapping) else ""
    if (
        isinstance(node, ast.Call)
        and isinstance(node.func, ast.Name)
        and node.func.id in _STATUS
        and not node.args
    ):
        return _STATUS[node.func.id]
    raise _unread(node, expression)


def evaluate(expression: str, context: Mapping[str, object]) -> object:
    """Evaluate `expression` as the runner does, on a run nobody canceled.

    A property nothing set reads as the empty string, as an output a step never
    wrote reads, and `&&` and `||` return an operand, as the runner's do. A form
    this does not read raises AssertionError.
    """

    def value(node: ast.expr) -> object:
        if isinstance(node, ast.BoolOp):
            conjunction = isinstance(node.op, ast.And)
            result: object = conjunction
            for operand in node.values:
                result = value(operand)
                if bool(result) != conjunction:
                    break
            return result
        if isinstance(node, ast.UnaryOp) and isinstance(node.op, ast.Not):
            return not value(node.operand)
        if (
            isinstance(node, ast.Compare)
            and len(node.ops) == 1
            and isinstance(node.ops[0], ast.Eq | ast.NotEq)
        ):
            same = value(node.left) == value(node.comparators[0])
            return same == isinstance(node.ops[0], ast.Eq)
        return _leaf(node, context, expression)

    return value(_parsed(expression))


@functools.cache
def _parsed(expression: str) -> ast.expr:
    """Parse an expression once; a contract reads one many times."""
    return ast.parse(spelled_in_python(expression), mode="eval").body
