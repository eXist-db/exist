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

(:~ XPath F&O 3.1 section 8.2.5 compares the signed number of months and seconds. :)
module namespace de="http://exist-db.org/xquery/test/duration-equal";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $de:negative := xs:duration("-PT0.1S");
declare variable $de:positive := xs:duration("PT0.1S");

declare
    %test:args("-PT0.1S", "PT0.1S") %test:assertFalse
    %test:args("-P1M", "P1M") %test:assertFalse
    %test:args("PT0.1S", "PT0.2S") %test:assertFalse
    %test:args("P1Y", "P365D") %test:assertFalse
    %test:args("-PT0.1S", "-PT0.10S") %test:assertTrue
    %test:args("-PT60.5S", "-PT1M0.5S") %test:assertTrue
    %test:args("P1Y1M1DT1H", "P13M1DT60M") %test:assertTrue
    %test:args("-PT0S", "P0M") %test:assertTrue
function de:eq($left as xs:string, $right as xs:string) {
    xs:duration($left) eq xs:duration($right)
};

declare %test:assertTrue
function de:ne() {
    $de:negative ne $de:positive
};

declare %test:assertFalse
function de:general-comparison() {
    $de:negative = $de:positive
};

declare %test:assertFalse
function de:day-time-on-the-right() {
    $de:negative eq xs:dayTimeDuration("PT0.1S")
};

declare %test:assertFalse
function de:day-time-on-the-left() {
    xs:dayTimeDuration("-PT0.1S") eq $de:positive
};

declare %test:assertTrue
function de:equal-values-of-mixed-types() {
    xs:dayTimeDuration("-PT0.1S") eq $de:negative
        and $de:negative eq xs:dayTimeDuration("-PT0.1S")
        and xs:yearMonthDuration("P1Y") eq xs:duration("P12M")
        and xs:duration("P12M") eq xs:yearMonthDuration("P1Y")
};

declare %test:assertEquals(2)
function de:distinct-values() {
    count(distinct-values(($de:negative, $de:positive)))
};

declare %test:assertEquals(1)
function de:index-of() {
    index-of(($de:negative, $de:positive), $de:negative)
};

declare
    %test:args("-PT0.1S", "PT0.1S") %test:assertFalse
    %test:args("PT0.1S", "PT0.2S") %test:assertFalse
    %test:args("P1Y", "P365D") %test:assertFalse
    %test:args("-PT60.5S", "-PT1M0.50S") %test:assertTrue
function de:deep-equal($left as xs:string, $right as xs:string) {
    deep-equal(xs:duration($left), xs:duration($right))
};

declare %test:assertFalse
function de:deep-equal-of-mixed-types() {
    deep-equal(xs:dayTimeDuration("-PT0.1S"), $de:positive)
};

(: A month has no fixed number of days, so months are compared before seconds. :)
declare %test:assertEquals("-P1M", "PT0.1S", "P30D", "P40D", "P1M", "P1Y")
function de:order-by-mixed-types() {
    for $duration in (
        xs:dayTimeDuration("P40D"), xs:yearMonthDuration("P1Y"), xs:dayTimeDuration("P30D"),
        xs:yearMonthDuration("P1M"), xs:dayTimeDuration("PT0.1S"), xs:yearMonthDuration("-P1M"))
    order by $duration
    return string($duration)
};

declare %test:assertError("XPTY0004")
function de:mixed-types-are-not-ordered() {
    xs:yearMonthDuration("P1M") gt xs:dayTimeDuration("P30D")
};
