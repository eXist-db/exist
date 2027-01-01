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
 : Tests for the arithmetic operators on an xs:decimal and an xs:integer, or a type derived from xs:integer. They work
 : on two xs:decimal values, so the fraction of the xs:decimal counts.
 :)
module namespace odi = "http://exist-db.org/test/op-decimal-integer";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

declare %private function odi:results($decimal as xs:decimal, $integer as xs:integer) as xs:string* {
    let $results := (
        $decimal + $integer, $decimal - $integer, $decimal * $integer, $decimal div $integer, $decimal mod $integer
    )
    return ($results ! string(.), string(every $result in $results satisfies $result instance of xs:decimal))
};

declare
    %test:args("7.5", "2") %test:assertEquals("9.5", "5.5", "15", "3.75", "1.5", "true")
    %test:args("-7.5", "2") %test:assertEquals("-5.5", "-9.5", "-15", "-3.75", "-1.5", "true")
    %test:args("0.5", "1") %test:assertEquals("1.5", "-0.5", "0.5", "0.5", "0.5", "true")
function odi:integer($decimal as xs:decimal, $integer as xs:integer) {
    odi:results($decimal, $integer)
};

declare
    %test:args("7.5", "2") %test:assertEquals("9.5", "5.5", "15", "3.75", "1.5", "true")
function odi:int($decimal as xs:decimal, $integer as xs:int) {
    odi:results($decimal, $integer)
};

declare
    %test:args("7.5", "2") %test:assertEquals("9.5", "5.5", "15", "3.75", "1.5", "true")
function odi:unsigned-byte($decimal as xs:decimal, $integer as xs:integer) {
    odi:results($decimal, xs:unsignedByte($integer))
};

declare
    %test:args("7.5", "-2") %test:assertEquals("5.5", "9.5", "-15", "-3.75", "1.5", "true")
function odi:negative-integer($decimal as xs:decimal, $integer as xs:negativeInteger) {
    odi:results($decimal, $integer)
};

declare
    %test:args("7.5", "0") %test:assertError("FOAR0001")
function odi:div-by-zero($decimal as xs:decimal, $integer as xs:integer) {
    $decimal div xs:unsignedByte($integer)
};

declare
    %test:args("7.5", "0") %test:assertError("FOAR0001")
function odi:mod-by-zero($decimal as xs:decimal, $integer as xs:integer) {
    $decimal mod xs:unsignedByte($integer)
};

declare %test:assertEquals(3)
function odi:whole-numbers() {
    (1.5, 2.25, 3)[. mod 1 = 0]
};
