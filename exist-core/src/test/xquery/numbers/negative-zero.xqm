(:
 : eXist-db Open Source Native XML Database
 : Copyright (C) 2001 The eXist-db Authors
 :
 : info@exist-db.org
 : http://www.exist-db.org
 :
 : This library is free software; you can redistribute it and/or
 : modify it under the terms of the GNU Lesser General Public
 : License as published by the Free Software Foundation; either
 : version 2.1 of the License, or (at your option) any later version.
 :
 : This library is distributed in the hope that it will be useful,
 : but WITHOUT ANY WARRANTY; without even the implied warranty of
 : MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 : Lesser General Public License for more details.
 :
 : You should have received a copy of the GNU Lesser General Public
 : License along with this library; if not, write to the Free Software
 : Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 :)
xquery version "3.1";

(:~
 : Negative zero and positive zero are one value to a comparison: op:numeric-equal and op:numeric-less-than follow
 : IEEE 754 equality, so -0 eq 0 and neither is less than the other. The sign of a zero stays visible where it matters
 : (serialization, division). The W3C suite for XQuery 3.1 reaches it only through assertions on results, such as
 : fn-ceiling-float-5, which expects ceiling(xs:float(-0.1e0)) to equal 0.0e0; it has no case for the operators or
 : fn:distinct-values. QT4 has compare-double-06 and compare-float-06, which need fn:compare on numbers first.
 :)
module namespace nz="http://exist-db.org/xquery/test/negative-zero";

declare namespace test="http://exist-db.org/xquery/xqsuite";

(: two doubles :)

declare
    %test:assertTrue
function nz:double-eq-double() {
    xs:double("-0") eq xs:double(0)
};

declare
    %test:assertFalse
function nz:double-lt-double() {
    xs:double("-0") lt xs:double(0)
};

declare
    %test:assertFalse
function nz:double-gt-double() {
    xs:double(0) gt xs:double("-0")
};

declare
    %test:assertTrue
function nz:double-le-double() {
    xs:double("-0") le xs:double(0)
};

declare
    %test:assertTrue
function nz:double-ge-double() {
    xs:double("-0") ge xs:double(0)
};

declare
    %test:assertFalse
function nz:double-ne-double() {
    xs:double("-0") ne xs:double(0)
};

declare
    %test:assertTrue
function nz:double-general-eq-reversed() {
    xs:double(0) = xs:double("-0")
};

(: a double and an integer or a decimal :)

declare
    %test:assertTrue
function nz:double-eq-integer() {
    xs:double("-0") = 0
};

declare
    %test:assertFalse
function nz:double-lt-integer() {
    xs:double("-0") < 0
};

declare
    %test:assertTrue
function nz:integer-eq-double() {
    0 = xs:double("-0")
};

declare
    %test:assertTrue
function nz:double-eq-decimal() {
    xs:double("-0") = 0.0
};

(: floats :)

declare
    %test:assertTrue
function nz:float-eq-float() {
    xs:float("-0") eq xs:float(0)
};

declare
    %test:assertFalse
function nz:float-lt-float() {
    xs:float("-0") lt xs:float(0)
};

declare
    %test:assertTrue
function nz:float-eq-double() {
    xs:float("-0") eq xs:double(0)
};

declare
    %test:assertTrue
function nz:double-eq-float() {
    xs:double("-0") eq xs:float(0)
};

declare
    %test:assertFalse
function nz:double-lt-float() {
    xs:double("-0") lt xs:float(0)
};

(: untyped values are cast to xs:double by a general comparison, and nodes are untyped :)

declare
    %test:assertTrue
function nz:untyped-eq-integer() {
    xs:untypedAtomic("-0") = 0
};

declare
    %test:assertFalse
function nz:untyped-lt-integer() {
    xs:untypedAtomic("-0") < 0
};

declare
    %test:assertTrue
function nz:untyped-ge-integer() {
    xs:untypedAtomic("-0") >= 0
};

declare
    %test:assertTrue
function nz:element-eq-integer() {
    <a>-0</a> = 0
};

declare
    %test:assertFalse
function nz:element-lt-integer() {
    <a>-0</a> < 0
};

declare
    %test:assertEquals("1 2")
function nz:elements-with-the-zeros-are-found-by-eq() {
    string-join((<r><a id="1">-0</a><a id="2">0</a><a id="3">7</a></r>/a[. = 0])/@id, " ")
};

declare
    %test:assertEquals("")
function nz:no-element-is-below-zero() {
    string-join((<r><a id="1">-0</a><a id="2">0</a><a id="3">7</a></r>/a[. < 0])/@id, " ")
};

(: functions that compare values :)

declare
    %test:assertEquals(1)
function nz:distinct-values-of-the-doubles() {
    count(distinct-values((xs:double("-0"), xs:double("0"))))
};

declare
    %test:assertEquals(1)
function nz:distinct-values-of-the-floats() {
    count(distinct-values((xs:float("-0"), xs:float("0"))))
};

declare
    %test:assertEquals(1)
function nz:distinct-values-of-a-double-and-a-float() {
    count(distinct-values((xs:double("-0"), xs:float("0"))))
};

declare
    %test:assertTrue
function nz:deep-equal-doubles() {
    deep-equal(xs:double("-0"), xs:double("0"))
};

declare
    %test:assertTrue
function nz:deep-equal-floats() {
    deep-equal(xs:float("-0"), xs:float("0"))
};

declare
    %test:assertEquals(1)
function nz:index-of-finds-the-negative-zero-for-zero() {
    index-of(xs:double("-0"), 0)
};

declare
    %test:assertEquals(1)
function nz:map-keys-are-the-same-key() {
    map:size(map:merge((map { xs:double("-0"): "a" }, map { xs:double("0"): "b" }), map { "duplicates": "use-first" }))
};

declare
    %test:assertEquals("-1 0 -0")
function nz:sort-keeps-equal-zeros-in-input-order() {
    string-join(sort((xs:double("0"), xs:double("-0"), xs:double("-1"))) ! string(.), " ")
};

(: the sign of a zero is still there :)

declare
    %test:assertEquals("-0")
function nz:negative-zero-is-serialized-with-its-sign() {
    string(xs:double("-0"))
};

declare
    %test:assertEquals("-INF")
function nz:division-by-negative-zero() {
    string(1 div xs:double("-0"))
};

declare
    %test:assertEquals("INF")
function nz:division-by-positive-zero() {
    string(1 div xs:double("0"))
};

declare
    %test:assertEquals("-INF")
function nz:float-division-by-negative-zero() {
    string(1 div xs:float("-0"))
};

(: other numbers are not affected :)

declare
    %test:assertTrue
function nz:below-zero-still-compares() {
    xs:double("-1") lt xs:double("-0")
};

declare
    %test:assertTrue
function nz:above-zero-still-compares() {
    xs:double("1e-300") gt xs:double("-0")
};

declare
    %test:assertFalse
function nz:nan-is-not-equal-to-zero() {
    xs:double("NaN") = xs:double("-0")
};
