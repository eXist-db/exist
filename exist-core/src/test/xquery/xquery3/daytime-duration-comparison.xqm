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

(:~ XPath F&O 3.1 section 8.2.3 compares the signed number of seconds. :)
module namespace dt="http://exist-db.org/xquery/test/daytime-duration-comparison";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:args("-PT0.1S", "PT0S") %test:assertTrue
    %test:args("-PT0.1S", "PT0.1S") %test:assertTrue
    %test:args("-PT1.9S", "-PT1.1S") %test:assertTrue
    %test:args("-PT0.00002S", "-PT0.00001S") %test:assertTrue
function dt:less-than($left as xs:string, $right as xs:string) {
    xs:dayTimeDuration($left) < xs:dayTimeDuration($right)
};

declare %test:assertTrue
function dt:opposite-signs-are-distinct() {
    xs:dayTimeDuration("-PT0.1S") ne xs:dayTimeDuration("PT0.1S")
};

declare %test:assertTrue
function dt:equivalent-units() {
    xs:dayTimeDuration("-PT60.5S") eq xs:dayTimeDuration("-PT1M0.50S")
};

declare %test:assertError("XPTY0004")
function dt:mixed-subtypes-are-not-ordered() {
    xs:dayTimeDuration("-PT0.1S") lt xs:yearMonthDuration("P1M")
};
