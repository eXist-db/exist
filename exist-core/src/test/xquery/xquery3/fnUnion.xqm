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
 : Regression tests for https://github.com/eXist-db/exist/issues/7183.
 :
 : A union of elements and attributes of a constructed document put all
 : the attributes before the elements, instead of each attribute right
 : after its element and before the element's children.
 :)
module namespace fnu="http://exist-db.org/xquery/test/function_union";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare
    %test:assertEquals("n=a1", "b=1", "n=1", "b=2", "n=2")
function fnu:in-memory-elements-and-attributes() as xs:string* {
    let $d := document { <r><a n="a1"><b n="1"/><b n="2"/></a></r> }
    return
        ($d//b | $d//@n) ! (name() || "=" || (self::attribute(), @n)[1])
};

declare
    %test:assertEquals("n=a1", "b=1", "n=1", "b=2", "n=2")
function fnu:in-memory-elements-and-attributes-union() as xs:string* {
    let $d := document { <r><a n="a1"><b n="1"/><b n="2"/></a></r> }
    return
        ($d//b union $d//@n) ! (name() || "=" || (self::attribute(), @n)[1])
};

declare
    %test:assertEquals("a", "b", "x", "c")
function fnu:in-memory-attribute-between-element-and-children() as xs:string* {
    let $d := document { <r><a/><b x="1"><c/></b></r> }
    return
        ($d//c | $d//@x | $d//b | $d//a) ! name()
};

declare
    %test:assertEquals("a", "x", "y")
function fnu:in-memory-attributes-after-their-element() as xs:string* {
    let $d := document { <r><a x="1" y="2"/></r> }
    return
        ($d//@y | $d//a | $d//@x) ! name()
};
