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

(:~ XPath F&O 3.1 section 19.1.1 requires the canonical representation. :)
module namespace dt="http://exist-db.org/xquery/test/daytime-duration-string";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:args("PT1M0.5S")       %test:assertEquals("PT1M0.5S")
    %test:args("P1DT0.5S")       %test:assertEquals("P1DT0.5S")
    %test:args("-PT1H0.0500S")   %test:assertEquals("-PT1H0.05S")
    %test:args("PT1.123456789S") %test:assertEquals("PT1.123456789S")
    %test:args("PT59.99999999S") %test:assertEquals("PT59.99999999S")
    %test:args("PT0.00000001S")  %test:assertEquals("PT0.00000001S")
    %test:args("P3000000000D")   %test:assertEquals("P3000000000D")
    %test:args("PT60.500S")      %test:assertEquals("PT1M0.5S")
    %test:args("PT86400.000S")   %test:assertEquals("P1D")
    %test:args("-PT0.000S")      %test:assertEquals("PT0S")
function dt:canonical-string($duration as xs:string) {
    string(xs:dayTimeDuration($duration))
};

declare %test:assertEquals("PT1M0.5S")
function dt:date-time-difference() {
    string(xs:dateTime("2026-01-01T00:01:00.5Z") - xs:dateTime("2026-01-01T00:00:00Z"))
};

declare %test:assertEquals("PT1M0.5S")
function dt:attribute-value() {
    let $a := <a b="{xs:dayTimeDuration('PT1M0.5S')}"/>
    return string($a/@b)
};
