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
module namespace ds="http://exist-db.org/xquery/test/duration-string";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:args("PT1.10S")            %test:assertEquals("PT1.1S")
    %test:args("PT1.0S")             %test:assertEquals("PT1S")
    %test:args("-PT1.50S")           %test:assertEquals("-PT1.5S")
    %test:args("PT60.500S")          %test:assertEquals("PT1M0.5S")
    %test:args("P1Y2M3DT4H5M6.700S") %test:assertEquals("P1Y2M3DT4H5M6.7S")
    %test:args("PT0.0000000100S")    %test:assertEquals("PT0.00000001S")
    %test:args("PT10S")              %test:assertEquals("PT10S")
    %test:args("PT20.0S")            %test:assertEquals("PT20S")
    %test:args("PT100S")             %test:assertEquals("PT1M40S")
    %test:args("PT60.000S")          %test:assertEquals("PT1M")
    %test:args("PT0.000S")           %test:assertEquals("PT0S")
function ds:canonical-string($duration as xs:string) {
    string(xs:duration($duration))
};

declare %test:assertEquals("PT1.1S")
function ds:cast-from-day-time-duration() {
    string(xs:duration(xs:dayTimeDuration("PT1.10S")))
};

declare %test:assertEquals("PT20S")
function ds:attribute-value() {
    let $a := <a b="{xs:duration('PT20.0S')}"/>
    return string($a/@b)
};
