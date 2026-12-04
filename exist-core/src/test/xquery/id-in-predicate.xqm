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
 : fn:id and fn:element-with-id in a predicate over several context nodes: $notes[id('k', .)] keeps each note whose
 : document has an element with the ID k. On stored nodes the predicate ran once for all the notes, so "." was the
 : whole sequence (XPTY0004, "exactly one, got 62"), and the elements found by the ID index carry no context, so the
 : forms without "." failed with "context is missing". See https://github.com/eXist-db/exist/issues/7112
 :
 : Each test evaluates the expression over the stored notes and over in-memory copies of them, with the optimizer on and
 : off, and returns the sorted n of the notes it keeps, one answer for each of the four ways. The answers are the ones
 : XPath gives.
 :)
module namespace idp="http://exist-db.org/xquery/test/id-in-predicate";

declare namespace test="http://exist-db.org/xquery/xqsuite";

declare variable $idp:COLLECTION_NAME := "test-id-in-predicate";
declare variable $idp:COLLECTION := "/db/" || $idp:COLLECTION_NAME;

declare
    %test:setUp
function idp:setup() {
    xmldb:create-collection("/db", $idp:COLLECTION_NAME),
    (: only the second document has the ID :)
    xmldb:store($idp:COLLECTION, "n1.xml", <note n="1"><p>no</p></note>),
    xmldb:store($idp:COLLECTION, "n2.xml", <note n="2"><p xml:id="agafia">here</p></note>),
    xmldb:store($idp:COLLECTION, "n3.xml", <note n="3"><p>no</p></note>)
};

declare
    %test:tearDown
function idp:tear-down() {
    xmldb:remove($idp:COLLECTION)
};

(:~ The sorted n of the notes the expression keeps. NOTES stands for the stored notes or for in-memory copies of them. :)
declare %private function idp:run($expr as xs:string, $stored as xs:boolean, $optimize as xs:boolean) as xs:string {
    let $stored-notes := "collection('" || $idp:COLLECTION || "')/note"
    let $notes := if ($stored) then $stored-notes else "(" || $stored-notes || " ! document { . }/note)"
    let $prolog := if ($optimize) then "" else "declare option exist:optimize 'enable=no'; "
    return util:eval($prolog || "string-join(sort((" || replace($expr, "NOTES", $notes) || ")/@n/string()), ' ')")
};

(:~ stored and optimized, stored and as written, in memory and optimized, in memory and as written :)
declare %private function idp:all($expr as xs:string) as xs:string {
    string-join(
        for $stored in (true(), false())
        for $optimize in (true(), false())
        return idp:run($expr, $stored, $optimize),
        "|")
};

declare
    %test:assertEquals("2|2|2|2")
function idp:id-of-the-context-item() {
    idp:all("NOTES[id('agafia', .)]")
};

declare
    %test:assertEquals("2|2|2|2")
function idp:id-of-the-implicit-context-item() {
    idp:all("NOTES[id('agafia')]")
};

declare
    %test:assertEquals("2|2|2|2")
function idp:id-of-one-context-item() {
    idp:all("NOTES[@n = '2'][id('agafia', .)]")
};

declare
    %test:assertEquals("|||")
function idp:id-that-no-document-has() {
    idp:all("NOTES[id('nothere', .)]")
};

(:~ The node is the same for every note, and its document has the ID: every note is kept. :)
declare
    %test:assertEquals("1 2 3|1 2 3|1 2 3|1 2 3")
function idp:id-of-a-fixed-node() {
    idp:all("let $notes := NOTES return $notes[id('agafia', $notes[@n = '2'])]")
};

declare
    %test:assertEquals("2|2|2|2")
function idp:element-with-id-of-the-context-item() {
    idp:all("NOTES[element-with-id('agafia', .)]")
};

declare
    %test:assertEquals("2|2|2|2")
function idp:element-with-id-of-the-implicit-context-item() {
    idp:all("NOTES[element-with-id('agafia')]")
};

declare
    %test:assertEquals("1 2 3|1 2 3|1 2 3|1 2 3")
function idp:element-with-id-of-a-fixed-node() {
    idp:all("let $notes := NOTES return $notes[element-with-id('agafia', $notes[@n = '2'])]")
};

