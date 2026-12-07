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

module namespace sts = "http://exist-db.org/test/runner/statistics";

declare namespace test = "http://exist-db.org/xquery/xqsuite";

(: two tests that read the query statistics, one failing and one passing by what they assert, and one that does not :)

declare
    %test:stats
    %test:assertXPath("false()")
function sts:reads-statistics-and-fails() {
    1
};

declare
    %test:stats
    %test:assertXPath("true()")
function sts:reads-statistics-and-passes() {
    1
};

declare
    %test:assertEquals("x")
function sts:reads-none() {
    "x"
};
